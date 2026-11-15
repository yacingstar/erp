package dz.erp.backend.platform.auth;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.platform.auth.AuthRepository.AccessRow;
import dz.erp.backend.platform.auth.AuthRepository.CompanyRow;
import dz.erp.backend.platform.auth.AuthRepository.DepotRow;
import dz.erp.backend.platform.auth.AuthRepository.LoginRow;
import dz.erp.backend.platform.auth.AuthRepository.StatusRow;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.tenant.TenantContext;
import dz.erp.backend.shared.tenant.TenantId;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Login, company selection, "who am I", and the per-request "is this session still allowed" check.
 * <p>
 * Login rules:
 * <ul>
 *   <li>login = phone OR email ({@link LoginIdentifiers});</li>
 *   <li>unknown login and wrong password give the SAME error ({@code INVALID_CREDENTIALS}), and an unknown login
 *       still costs one bcrypt check, so neither the message nor the response time tells whether an account
 *       exists;</li>
 *   <li>5 wrong passwords in a row lock the account for 15 minutes (rule in SQL: auth_record_login_result).
 *       While locked, even the right password is refused;</li>
 *   <li>the specific refusals (locked, inactive user, tenant not ACTIVE, subscription expired) are only told to
 *       someone who typed the RIGHT password: a stranger only ever sees {@code INVALID_CREDENTIALS}.</li>
 * </ul>
 */
@Service
class AuthService {

	private static final Log logger = LogFactory.getLog(AuthService.class);

	private static final String TENANT_ACTIVE = "ACTIVE";

	private static final Set<String> ALL_PERMISSIONS = Arrays.stream(Permission.values())
		.map(Permission::code)
		.collect(Collectors.toUnmodifiableSet());

	private final AuthRepository repository;

	private final PasswordEncoder passwordEncoder;

	private final TransactionTemplate tx;

	private final TransactionTemplate readOnlyTx;

	/** Checked against when the login is unknown, so that case takes as long as a wrong password. */
	private final String dummyPasswordHash;

	/** Finds and deletes the sessions of one user (spring_session table). */
	private final UserSessions sessions;

	AuthService(AuthRepository repository, PasswordEncoder passwordEncoder, PlatformTransactionManager transactionManager,
			UserSessions sessions) {
		this.repository = repository;
		this.sessions = sessions;
		this.passwordEncoder = passwordEncoder;
		this.tx = new TransactionTemplate(transactionManager);
		this.readOnlyTx = new TransactionTemplate(transactionManager);
		this.readOnlyTx.setReadOnly(true);
		this.dummyPasswordHash = passwordEncoder.encode("not-a-real-password-only-for-timing");
	}

	// ---------- login ----------

	/** Checks the credentials and returns the logged-in user (with a company if the user has exactly one). */
	CurrentUser login(String rawLogin, String rawPassword) {
		String login = LoginIdentifiers.normalizeLogin(rawLogin);
		Optional<LoginRow> found = tx.execute(status -> repository.findForLogin(login));

		if (found.isEmpty()) {
			passwordMatches(rawPassword, dummyPasswordHash);          // same cost as a wrong password
			throw invalidCredentials();
		}
		LoginRow row = found.get();
		boolean passwordOk = passwordMatches(rawPassword, row.passwordHash());

		if (row.lockedUntil() != null && row.lockedUntil().toInstant().isAfter(Instant.now())) {
			// locked: refused even with the right password; the attempt is not counted
			if (passwordOk) {
				throw new AccountLockedException(row.lockedUntil().toInstant());
			}
			throw invalidCredentials();
		}

		if (!passwordOk) {
			tx.executeWithoutResult(status -> repository.recordLoginResult(row.userId(), false));
			throw invalidCredentials();
		}

		// right password: from here the person may know why they are refused
		if (!row.userActive()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "USER_INACTIVE", "Ce compte utilisateur est désactivé.");
		}
		if (!TENANT_ACTIVE.equals(row.tenantStatus())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "TENANT_INACTIVE",
					"L'accès de votre entreprise est suspendu. Contactez le support.");
		}
		if (row.subscriptionEndsOn().isBefore(AlgeriaTime.today())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "SUBSCRIPTION_EXPIRED",
					"L'abonnement de votre entreprise a expiré. Contactez le support.",
					Map.of("subscriptionEndsOn", row.subscriptionEndsOn().toString()));
		}

		tx.executeWithoutResult(status -> repository.recordLoginResult(row.userId(), true));

		TenantId tenant = TenantId.of(row.tenantId());
		return TenantContext.callAs(tenant, () -> tx.execute(status -> {
			boolean owner = repository.user(row.userId()).orElseThrow().owner();
			List<CompanyRow> companies = accessibleCompanies(row.userId(), owner);
			return companies.size() == 1
					? userInCompany(row.userId(), tenant, owner, companies.getFirst().id())
					: CurrentUser.withoutCompany(row.userId(), tenant, owner);
		}));
	}

	private boolean passwordMatches(String rawPassword, String hash) {
		try {
			return passwordEncoder.matches(rawPassword == null ? "" : rawPassword, hash);
		}
		catch (IllegalArgumentException ex) {                      // hash without a known {id} prefix
			logger.warn("password hash in an unknown format: login refused");
			return false;
		}
	}

	private static ApiException invalidCredentials() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
				"Identifiant ou mot de passe incorrect.");
	}

	// ---------- company selection ----------

	/** The same user, now working in {@code companyId}. Must run inside the user's scope (tenant set). */
	CurrentUser selectCompany(CurrentUser current, long companyId) {
		return tx.execute(status -> {
			boolean owner = repository.user(current.userId()).orElseThrow().owner();
			return userInCompany(current.userId(), current.tenantId(), owner, companyId);
		});
	}

	/**
	 * Permissions and depots of a user in one company:
	 * <ul>
	 *   <li>owner: every permission, every active depot of the company;</li>
	 *   <li>others: union of the permissions of their roles in that company (user_access + role_permission); depots =
	 *       all active depots if one access row has depot_id NULL, else the listed ones.</li>
	 * </ul>
	 * Runs inside a transaction of the user's tenant: a company of another tenant is invisible (RLS), so it is
	 * refused like a company without access.
	 */
	private CurrentUser userInCompany(long userId, TenantId tenant, boolean owner, long companyId) {
		if (repository.activeCompany(companyId).isEmpty()) {
			throw companyNotAccessible();
		}
		Set<Long> companyDepots = repository.activeDepots(companyId).stream()
			.map(DepotRow::id)
			.collect(Collectors.toSet());
		if (owner) {
			return new CurrentUser(userId, tenant, companyId, companyDepots, ALL_PERMISSIONS, true);
		}

		List<AccessRow> access = repository.access(userId, companyId);
		if (access.isEmpty()) {
			throw companyNotAccessible();
		}
		boolean allDepots = access.stream().anyMatch(row -> row.depotId() == null);
		Set<Long> depots = new HashSet<>(companyDepots);
		if (!allDepots) {
			depots.retainAll(access.stream().map(AccessRow::depotId).collect(Collectors.toSet()));
		}
		Set<String> permissions = access.stream()
			.map(AccessRow::permission)
			.filter(code -> code != null && Permission.fromCode(code).isPresent())   // unknown codes are ignored
			.collect(Collectors.toSet());
		return new CurrentUser(userId, tenant, companyId, depots, permissions, false);
	}

	private List<CompanyRow> accessibleCompanies(long userId, boolean owner) {
		return owner ? repository.activeCompanies() : repository.activeCompaniesOf(userId);
	}

	private static ApiException companyNotAccessible() {
		return new ApiException(HttpStatus.FORBIDDEN, "COMPANY_NOT_ACCESSIBLE",
				"Vous n'avez pas accès à cette société.");
	}

	// ---------- per-request check ----------

	/** Result of the per-request check of a logged-in session. */
	enum SessionCheck {
		/** Everything still allowed. */
		VALID,
		/** User, tenant and subscription OK, but the current company is no longer active / accessible. */
		COMPANY_LOST,
		/** User inactive or gone, tenant not ACTIVE, or subscription expired: the session must end. */
		INVALID
	}

	/**
	 * @param passwordChangeRequired the user still has a temporary password (must_change_password): the session may
	 *                               only change it, read "me" and log out (never true with INVALID)
	 */
	record SessionStatus(SessionCheck check, boolean passwordChangeRequired) {
	}

	/**
	 * Cheap check done on every authenticated request (one indexed query): the user is still active, the tenant
	 * still ACTIVE and its subscription not expired, and the current company (if one is selected) is still active
	 * and accessible to the user. INVALID also if the user no longer exists in that tenant. Also says whether the
	 * user must still replace a temporary password.
	 */
	SessionStatus checkSession(CurrentUser user) {
		Optional<StatusRow> status = TenantContext.callAs(user.tenantId(),
				() -> readOnlyTx.execute(s -> repository.status(user.userId(), user.companyId())));
		if (status.isEmpty()
				|| !status.get().userActive()
				|| !TENANT_ACTIVE.equals(status.get().tenantStatus())
				|| status.get().subscriptionEndsOn().isBefore(AlgeriaTime.today())) {
			return new SessionStatus(SessionCheck.INVALID, false);
		}
		return new SessionStatus(status.get().companyOk() ? SessionCheck.VALID : SessionCheck.COMPANY_LOST,
				status.get().mustChangePassword());
	}

	// ---------- own account: password, language ----------

	/** Shortest accepted new password, in characters. */
	static final int PASSWORD_MIN_LENGTH = 8;

	/** bcrypt only uses the first 72 bytes of a password (and Spring Security refuses longer ones). */
	static final int PASSWORD_MAX_BYTES = 72;

	/**
	 * Changes the password of the logged-in user, then ends all their OTHER sessions (other browsers / devices),
	 * keeping {@code keepSessionId} (the session that asked). Must run inside the user's scope (tenant set).
	 * <p>
	 * A wrong current password counts as a failed login ({@code auth_record_login_result(user, false)}), so a stolen
	 * open session can't be used to guess the password without limit. If that failure locks the account, every
	 * session of the user is ended and {@link AccountLockedException} (423 ACCOUNT_LOCKED) is thrown.
	 * <p>
	 * Errors (400): {@code CURRENT_PASSWORD_INVALID}, {@code PASSWORD_TOO_SHORT}, {@code PASSWORD_TOO_LONG},
	 * {@code PASSWORD_UNCHANGED}. Never 401: for the SPA a 401 means "your session is gone".
	 */
	void changePassword(CurrentUser user, String currentPassword, String newPassword, String keepSessionId) {
		if (newPassword.codePointCount(0, newPassword.length()) < PASSWORD_MIN_LENGTH) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_SHORT",
					"Le nouveau mot de passe doit contenir au moins " + PASSWORD_MIN_LENGTH + " caractères.",
					Map.of("minLength", PASSWORD_MIN_LENGTH));
		}
		if (newPassword.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_TOO_LONG", "Le nouveau mot de passe est trop long.",
					Map.of("maxBytes", PASSWORD_MAX_BYTES));
		}
		Boolean changed = tx.execute(status -> {
			String hash = repository.passwordHash(user.userId()).orElseThrow();
			if (!passwordMatches(currentPassword, hash)) {
				return false;                                         // counted below, in its own transaction
			}
			if (newPassword.equals(currentPassword)) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "PASSWORD_UNCHANGED",
						"Le nouveau mot de passe doit être différent de l'actuel.");
			}
			repository.updatePassword(user.userId(), passwordEncoder.encode(newPassword));   // "{bcrypt}$2a$..."
			return true;
		});
		if (!Boolean.TRUE.equals(changed)) {
			throw wrongCurrentPassword(user);
		}
		endOtherSessions(user, keepSessionId);
	}

	/**
	 * Counts the wrong current password like a failed login (committed, even though the request fails). If THIS
	 * failure locked the account (locked_until changed and is in the future), all sessions of the user are ended.
	 */
	private ApiException wrongCurrentPassword(CurrentUser user) {
		Instant newLock = tx.execute(status -> {
			Optional<Instant> before = repository.lockedUntil(user.userId());
			repository.recordLoginResult(user.userId(), false);
			Optional<Instant> after = repository.lockedUntil(user.userId());
			return after.filter(until -> until.isAfter(Instant.now()) && !after.equals(before)).orElse(null);
		});
		if (newLock != null) {
			endOtherSessions(user, null);                             // null = keep none: all sessions end
			return new AccountLockedException(newLock);
		}
		return new ApiException(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD_INVALID",
				"Le mot de passe actuel est incorrect.");
	}

	/** Deletes every session of this user except {@code keepSessionId} ({@code null} = delete them all). */
	void endOtherSessions(CurrentUser user, String keepSessionId) {
		sessions.endAllExcept(user.userId(), keepSessionId);
	}

	/** Must run inside the user's scope (tenant set). */
	void changeLanguage(CurrentUser user, String language) {
		tx.executeWithoutResult(status -> repository.updateLanguage(user.userId(), language));
	}

	// ---------- who am I ----------

	/** Must run inside the user's scope (tenant set). */
	MeResponse me(CurrentUser user) {
		return readOnlyTx.execute(status -> {
			AuthRepository.UserRow u = repository.user(user.userId()).orElseThrow();
			AuthRepository.TenantRow t = repository.tenant(user.tenantId().value()).orElseThrow();
			List<MeResponse.Company> companies = accessibleCompanies(user.userId(), u.owner()).stream()
				.map(AuthService::toCompany)
				.toList();
			MeResponse.Company current = user.company()
				.flatMap(repository::activeCompany)
				.map(AuthService::toCompany)
				.orElse(null);
			List<MeResponse.Depot> depots = user.company()
				.map(repository::activeDepots)
				.orElse(List.of())
				.stream()
				.filter(d -> user.canUseDepot(d.id()))
				.map(d -> new MeResponse.Depot(d.id(), d.code(), d.name()))
				.toList();
			return new MeResponse(
					new MeResponse.User(u.id(), u.fullName(), u.phone(), u.email(), u.language(), u.owner(),
							u.mustChangePassword()),
					new MeResponse.Tenant(t.id(), t.name(), t.subscriptionEndsOn()),
					current, companies, depots,
					user.permissions().stream().sorted().toList());
		});
	}

	private static MeResponse.Company toCompany(CompanyRow c) {
		return new MeResponse.Company(c.id(), c.legalName(), c.tradeName(), c.currency());
	}

}
