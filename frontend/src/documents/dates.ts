/** Dates of document forms: kept as 'yyyy-MM-dd' text in the form, like the API. */
import dayjs, { type Dayjs } from 'dayjs'

/** Form.Item props for a date stored as 'yyyy-MM-dd': `<Form.Item name="docDate" {...dateItem}><DateInput /></Form.Item>`. */
export const dateItem = {
  getValueProps: (value: string | null | undefined) => ({ value: value ? dayjs(value) : null }),
  normalize: (value: Dayjs | null) => (value ? value.format('YYYY-MM-DD') : null),
}

export function todayText(): string {
  return dayjs().format('YYYY-MM-DD')
}
