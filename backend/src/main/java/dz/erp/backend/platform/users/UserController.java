package dz.erp.backend.platform.users;

import java.util.List;

import jakarta.validation.Valid;

import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.web.Inputs;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Users of the tenant (all endpoints: platform.users.manage in the current company; what a non-owner manager sees
 * and changes is limited to the companies where they have that permission, see ManagerRights).
 * <pre>
 * GET    /api/settings/users?q=&status=active|archived|all&companyId=   list (not paged; archived = inactive)
 * GET    /api/settings/users/options          companies + depots the manager may give, active roles
 * GET    /api/settings/users/{id}             detail + accesses
 * POST   /api/settings/users                  {fullName, phone, email, language, owner} → 201 {user, temporaryPassword}
 * PUT    /api/settings/users/{id}             same body (identity, language, owner)
 * POST   /api/settings/users/{id}/deactivate | /reactivate
 * POST   /api/settings/users/{id}/reset-password   → {temporaryPassword}; must change it; sessions ended
 * POST   /api/settings/users/{id}/unlock      clears the lock after too many wrong passwords
 * POST   /api/settings/users/{id}/accesses                {companyId, depotId|null, roleId} → 201 detail
 * PUT    /api/settings/users/{id}/accesses/{accessId}     same body → detail
 * DELETE /api/settings/users/{id}/accesses/{accessId}     → detail
 * </pre>
 * The temporary password is in the answer ONCE; only its bcrypt hash is stored.
 */
@RestController
@RequestMapping("/api/settings/users")
class UserController {

	private final UserService service;

	UserController(UserService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(UsersAccess.MANAGE)
	List<UserDto.ListItem> list(@RequestParam(required = false) String q,
			@RequestParam(required = false) String status, @RequestParam(required = false) Long companyId) {
		return service.list(Inputs.clean(q), ArchiveFilter.parse(status), companyId);
	}

	@GetMapping("/options")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Options options() {
		return service.options();
	}

	@GetMapping("/{id}")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail get(@PathVariable long id) {
		return service.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Created create(@Valid @RequestBody UserDto.Request body) {
		return service.create(body);
	}

	@PutMapping("/{id}")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail update(@PathVariable long id, @Valid @RequestBody UserDto.Request body) {
		return service.update(id, body);
	}

	@PostMapping("/{id}/deactivate")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail deactivate(@PathVariable long id) {
		return service.deactivate(id);
	}

	@PostMapping("/{id}/reactivate")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail reactivate(@PathVariable long id) {
		return service.reactivate(id);
	}

	@PostMapping("/{id}/reset-password")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.PasswordReset resetPassword(@PathVariable long id) {
		return service.resetPassword(id);
	}

	@PostMapping("/{id}/unlock")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail unlock(@PathVariable long id) {
		return service.unlock(id);
	}

	@PostMapping("/{id}/accesses")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail addAccess(@PathVariable long id, @Valid @RequestBody UserDto.AccessRequest body) {
		return service.addAccess(id, body);
	}

	@PutMapping("/{id}/accesses/{accessId}")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail updateAccess(@PathVariable long id, @PathVariable long accessId,
			@Valid @RequestBody UserDto.AccessRequest body) {
		return service.updateAccess(id, accessId, body);
	}

	@DeleteMapping("/{id}/accesses/{accessId}")
	@PreAuthorize(UsersAccess.MANAGE)
	UserDto.Detail removeAccess(@PathVariable long id, @PathVariable long accessId) {
		return service.removeAccess(id, accessId);
	}

}
