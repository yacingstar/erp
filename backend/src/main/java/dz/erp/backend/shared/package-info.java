/**
 * Shared kernel: cross-cutting code every module may use (tenant context, base types). No business logic here.
 * <p>
 * OPEN module: all its packages (including sub-packages like {@code shared.tenant}) are visible to the other
 * modules, and it is listed in {@code @Modulithic(sharedModules)} so module tests always load it.
 */
@ApplicationModule(displayName = "Shared kernel", type = ApplicationModule.Type.OPEN)
package dz.erp.backend.shared;

import org.springframework.modulith.ApplicationModule;
