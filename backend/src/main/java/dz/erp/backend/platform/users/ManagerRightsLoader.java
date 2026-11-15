package dz.erp.backend.platform.users;

import dz.erp.backend.platform.users.UserRepository.CompanyRow;
import dz.erp.backend.shared.security.CurrentUserContext;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the {@link ManagerRights} of the logged-in user, inside the caller's transaction. */
@Component
class ManagerRightsLoader {

	private final UserRepository repository;

	ManagerRightsLoader(UserRepository repository) {
		this.repository = repository;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	ManagerRights current() {
		long userId = CurrentUserContext.require().userId();
		UserRepository.UserRow manager = repository.user(userId).orElseThrow();
		return ManagerRights.of(manager, repository.activeCompanies().stream().map(CompanyRow::id).toList(),
				manager.owner() ? java.util.Map.of() : repository.permissionsByCompany(userId));
	}

}
