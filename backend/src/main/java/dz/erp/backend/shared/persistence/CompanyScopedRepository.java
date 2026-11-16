package dz.erp.backend.shared.persistence;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;

/**
 * Base repository of company-scoped entities.
 * <p>
 * On purpose it extends the bare {@link Repository} and NOT {@code JpaRepository}: there is no {@code findById} and
 * no {@code findAll()} without a company. The only lookup by id is {@link #findByIdAndCompanyId}, so a row of
 * another company of the same tenant (which RLS does NOT hide) is simply "not found". Lists use specifications that
 * always start with {@link Specs#inCompany}.
 */
@NoRepositoryBean
public interface CompanyScopedRepository<T extends CompanyScopedEntity> extends Repository<T, Long>,
		JpaSpecificationExecutor<T> {

	<S extends T> S save(S entity);

	<S extends T> List<S> saveAll(Iterable<S> entities);

	/** Saves and sends the SQL now (needed when the next statement depends on it, e.g. a unique index). */
	<S extends T> S saveAndFlush(S entity);

	void flush();

	/** The row with this id IN THIS COMPANY; empty for an unknown id and for a row of another company. */
	Optional<T> findByIdAndCompanyId(long id, long companyId);

	/**
	 * Same, locked ({@code SELECT ... FOR UPDATE}) until the transaction ends: two saves of the same row run one after
	 * the other, so the optimistic-locking check ({@link Versions#check}) can't be passed twice with the same version.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<T> findForUpdateByIdAndCompanyId(long id, long companyId);

}
