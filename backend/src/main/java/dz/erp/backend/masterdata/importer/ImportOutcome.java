package dz.erp.backend.masterdata.importer;

import java.util.List;

/** What an importer found (and did, on commit). Turned into an {@link ImportReport} by {@link ImportService}. */
record ImportOutcome(int totalRows, int toCreate, int toUpdate, RowChecker checker, List<String> newFamilies) {
}
