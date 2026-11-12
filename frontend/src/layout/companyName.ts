import type { Company } from '../api/auth'

/** The name to show for a company: its trade name if it has one, else its legal name. */
export function companyName(company: Company): string {
  return company.tradeName ?? company.legalName
}
