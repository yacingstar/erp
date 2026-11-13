package dz.erp.backend.platform.settings;

import java.util.Optional;

import org.springframework.data.repository.Repository;

/** Only what the settings need: load one company by id (always the CURRENT one, see the service). */
interface CompanyRepository extends Repository<Company, Long> {

	Optional<Company> findById(Long id);

	Company saveAndFlush(Company company);

}
