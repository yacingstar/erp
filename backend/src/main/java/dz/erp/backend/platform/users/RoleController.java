package dz.erp.backend.platform.users;

import java.util.List;

import jakarta.validation.Valid;

import dz.erp.backend.shared.persistence.ArchiveFilter;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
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
 * Roles of the tenant (all endpoints: platform.users.manage).
 * <pre>
 * GET  /api/settings/roles?status=active|archived|all   system + custom roles, with permissions and user count
 * GET  /api/settings/roles/permissions                   the permission catalogue, grouped (FR + AR descriptions)
 * GET  /api/settings/roles/{id}
 * POST /api/settings/roles        {name, permissions: [codes]} → 201 (a custom role; "Dupliquer" = POST a copy)
 * PUT  /api/settings/roles/{id}   same body; custom roles only (system: 409 SYSTEM_ROLE_READ_ONLY)
 * POST /api/settings/roles/{id}/archive (ROLE_IN_USE) | /unarchive
 * </pre>
 */
@RestController
@RequestMapping("/api/settings/roles")
class RoleController {

	private final RoleService service;

	RoleController(RoleService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(UsersAccess.MANAGE)
	List<RoleDto.Role> list(@RequestParam(required = false) String status) {
		return service.list(ArchiveFilter.parse(status));
	}

	@GetMapping("/permissions")
	@PreAuthorize(UsersAccess.MANAGE)
	List<RoleDto.PermissionGroupDto> permissions() {
		return RoleService.catalogue();
	}

	@GetMapping("/{id}")
	@PreAuthorize(UsersAccess.MANAGE)
	RoleDto.Role get(@PathVariable long id) {
		return service.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(UsersAccess.MANAGE)
	RoleDto.Role create(@Valid @RequestBody RoleDto.Request body) {
		return service.create(body);
	}

	@PutMapping("/{id}")
	@PreAuthorize(UsersAccess.MANAGE)
	RoleDto.Role update(@PathVariable long id, @Valid @RequestBody RoleDto.Request body) {
		return service.update(id, body);
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(UsersAccess.MANAGE)
	RoleDto.Role archive(@PathVariable long id) {
		return service.archive(id);
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(UsersAccess.MANAGE)
	RoleDto.Role unarchive(@PathVariable long id) {
		return service.unarchive(id);
	}

}
