/**
 * Printing: PDF documents (A4, 80 mm ticket) in French, Arabic or both, from Thymeleaf HTML templates converted by
 * Gotenberg (headless Chromium). Other modules give a {@link dz.erp.backend.printing.PrintDocument} to
 * {@link dz.erp.backend.printing.DocumentPrinter}; the company header comes from the platform module.
 */
@ApplicationModule(displayName = "Printing")
package dz.erp.backend.printing;

import org.springframework.modulith.ApplicationModule;
