package dz.erp.backend.masterdata.product;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.masterdata.common.MasterDataAccess;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;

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
 * <pre>
 * GET  /api/masterdata/products?q=&status=&familyId=&page=&size=&sort=   page of ListItem        masterdata.view
 * GET  /api/masterdata/products/lookup?q=&priceLevelId=                  for document lines      masterdata.view
 * GET  /api/masterdata/products/{id}                                     Detail (+ packagings)   masterdata.view
 * POST /api/masterdata/products                       → 201 Detail                               masterdata.edit
 * PUT  /api/masterdata/products/{id}                                                             masterdata.edit
 * POST /api/masterdata/products/{id}/archive | /unarchive                                        masterdata.edit
 * POST /api/masterdata/products/{id}/packagings       → 201 Packaging                            masterdata.edit
 * PUT  /api/masterdata/products/{id}/packagings/{packagingId}                                    masterdata.edit
 * POST /api/masterdata/products/{id}/packagings/{packagingId}/archive | /unarchive               masterdata.edit
 * GET  /api/masterdata/products/{id}/prices          price grid                                  masterdata.view
 * PUT  /api/masterdata/products/{id}/prices          {prices:[{priceLevelId,packagingId,priceHt}]} masterdata.prices.edit
 * </pre>
 * Sort fields: code, nameFr, nameAr, barcode, createdAt, updatedAt (default code).
 */
@RestController
@RequestMapping("/api/masterdata/products")
class ProductController {

	private final ProductService products;

	private final PriceGridService priceGrid;

	private final ProductLookupService lookup;

	ProductController(ProductService products, PriceGridService priceGrid, ProductLookupService lookup) {
		this.products = products;
		this.priceGrid = priceGrid;
		this.lookup = lookup;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	PageResponse<ProductDto.ListItem> list(@RequestParam(required = false) String q,
			@RequestParam(required = false) String status, @RequestParam(required = false) @Positive Long familyId,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return products.list(new ProductService.Filter(Inputs.clean(q), ArchiveFilter.parse(status), familyId),
				PageRequests.of(page, size, sort, ProductService.SORTABLE, "code"));
	}

	@GetMapping("/lookup")
	@PreAuthorize(MasterDataAccess.VIEW)
	List<ProductDto.LookupResult> lookup(@RequestParam @NotBlank @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) @Positive Long priceLevelId) {
		return lookup.lookup(q.strip(), priceLevelId);
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	ProductDto.Detail get(@PathVariable long id) {
		return products.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Detail create(@Valid @RequestBody ProductDto.Request body) {
		return products.create(body.toData());
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Detail update(@PathVariable long id, @Valid @RequestBody ProductDto.Request body) {
		return products.update(id, body.toData(), body.version());
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Detail archive(@PathVariable long id) {
		return products.archive(id);
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Detail unarchive(@PathVariable long id) {
		return products.unarchive(id);
	}

	// ---------- packagings ----------

	@PostMapping("/{id}/packagings")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Packaging addPackaging(@PathVariable long id, @Valid @RequestBody ProductDto.PackagingRequest body) {
		return products.addPackaging(id, body);
	}

	@PutMapping("/{id}/packagings/{packagingId}")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Packaging updatePackaging(@PathVariable long id, @PathVariable long packagingId,
			@Valid @RequestBody ProductDto.PackagingRequest body) {
		return products.updatePackaging(id, packagingId, body);
	}

	@PostMapping("/{id}/packagings/{packagingId}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Packaging archivePackaging(@PathVariable long id, @PathVariable long packagingId) {
		return products.archivePackaging(id, packagingId);
	}

	@PostMapping("/{id}/packagings/{packagingId}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductDto.Packaging unarchivePackaging(@PathVariable long id, @PathVariable long packagingId) {
		return products.unarchivePackaging(id, packagingId);
	}

	// ---------- prices ----------

	@GetMapping("/{id}/prices")
	@PreAuthorize(MasterDataAccess.VIEW)
	ProductDto.PriceGrid prices(@PathVariable long id) {
		return priceGrid.grid(id);
	}

	@PutMapping("/{id}/prices")
	@PreAuthorize(MasterDataAccess.PRICES_EDIT)
	ProductDto.PriceGrid replacePrices(@PathVariable long id, @Valid @RequestBody ProductDto.PricesRequest body) {
		return priceGrid.replace(id, body.prices(), body.version());
	}

}
