import { Tag, type TableColumnsType } from 'antd'
import type { TFunction } from 'i18next'
import type { ListRow } from './ListPage'

/** Column "Actif / Archivé" (a coloured tag). */
export function activeColumn<Row extends ListRow>(t: TFunction): TableColumnsType<Row>[number] {
  return {
    key: 'active',
    title: t('common.status'),
    width: 110,
    render: (_value, row) =>
      row.active ? <Tag color="green">{t('common.active')}</Tag> : <Tag>{t('common.archived')}</Tag>,
  }
}
