import { Alert, App, Button, Empty, Flex, Form, Input, Segmented, Skeleton, Tag, Tree, TreeSelect, Typography } from 'antd'
import type { DataNode } from 'antd/es/tree'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { EntityDrawer } from '../crud/EntityDrawer'
import { STATUS_FILTERS, type StatusFilter } from '../crud/listQuery'
import { LIMITS, maxLength, required } from '../crud/rules'
import { useDrawerSelection } from '../crud/useDrawerSelection'
import { errorMessage } from '../i18n/errorMessage'
import { families, useFamilyTree } from './api'
import { useFamilyTreeOptions } from './options'
import type { Family, FamilyNode } from './types'

interface FamilyForm {
  name: string
  parentId: number | null
}

/**
 * Familles: the product families as a tree (a family may have sub-families). Click a family to edit it; each line
 * has "+" (add a sub-family) and Archiver / Désarchiver. Same status filter as the lists.
 */
export default function FamiliesPage() {
  const { t } = useTranslation()
  const { modal, message } = App.useApp()
  const { hasPermission } = useSession()
  const canEdit = hasPermission('masterdata.edit')
  const [status, setStatus] = useState<StatusFilter>('active')
  const tree = useFamilyTree(status)
  const drawer = useDrawerSelection(families)
  const archive = families.useArchiveActions()
  // "+" on a line: the new family starts under that one
  const [newParentId, setNewParentId] = useState<number | null>(null)
  const parentOptions = useFamilyTreeOptions(drawer.isEdit ? drawer.detail?.id : undefined)

  function confirmArchive(node: FamilyNode) {
    const archiving = node.active
    modal.confirm({
      title: t(archiving ? 'list.archiveTitle' : 'list.unarchiveTitle', { name: node.name }),
      content: t(archiving ? 'list.archiveText' : 'list.unarchiveText'),
      okText: t(archiving ? 'common.archive' : 'common.unarchive'),
      cancelText: t('common.cancel'),
      okButtonProps: archiving ? { danger: true } : undefined,
      onOk: async () => {
        try {
          await (archiving ? archive.archive(node.id) : archive.unarchive(node.id))
          void message.success(t(archiving ? 'list.archived' : 'list.unarchived'))
        } catch (error) {
          void message.error(errorMessage(t, error))
        }
      },
    })
  }

  function toTreeData(nodes: FamilyNode[]): DataNode[] {
    return nodes.map((node) => ({
      key: node.id,
      title: (
        <Flex gap={8} align="center" style={{ opacity: node.active ? 1 : 0.55 }}>
          <span>{node.name}</span>
          {!node.active && <Tag>{t('common.archived')}</Tag>}
          {canEdit && (
            <>
              {node.active && (
                <Button
                  size="small"
                  type="link"
                  onClick={(event) => {
                    event.stopPropagation()
                    setNewParentId(node.id)
                    drawer.openNew()
                  }}
                >
                  {t('families.addChild')}
                </Button>
              )}
              <Button
                size="small"
                type="link"
                danger={node.active}
                onClick={(event) => {
                  event.stopPropagation()
                  confirmArchive(node)
                }}
              >
                {t(node.active ? 'common.archive' : 'common.unarchive')}
              </Button>
            </>
          )}
        </Flex>
      ),
      children: toTreeData(node.children),
    }))
  }

  return (
    <Flex vertical gap={16}>
      <Typography.Title level={3} style={{ margin: 0 }}>
        {t('families.title')}
      </Typography.Title>

      <Flex wrap gap={12} align="center" justify="space-between">
        <Segmented<StatusFilter>
          aria-label={t('list.statusLabel')}
          value={status}
          onChange={setStatus}
          options={STATUS_FILTERS.map((value) => ({ value, label: t(`list.status.${value}`) }))}
        />
        {canEdit && (
          <Button
            type="primary"
            onClick={() => {
              setNewParentId(null)
              drawer.openNew()
            }}
          >
            {t('families.new')}
          </Button>
        )}
      </Flex>

      {tree.error && (
        <Alert
          type="error"
          showIcon
          title={errorMessage(t, tree.error)}
          action={
            <Button size="small" onClick={() => void tree.refetch()}>
              {t('common.retry')}
            </Button>
          }
        />
      )}
      {tree.isPending ? (
        <Skeleton active />
      ) : tree.data !== undefined && tree.data.length === 0 ? (
        <Empty description={t('list.empty')} />
      ) : (
        tree.data !== undefined && (
          <Tree
            key={status} // a new status = a new tree, opened on all its levels
            blockNode
            defaultExpandAll
            selectedKeys={[]}
            treeData={toTreeData(tree.data)}
            onSelect={(keys) => {
              if (keys.length > 0) drawer.openEdit(Number(keys[0]))
            }}
          />
        )
      )}

      <EntityDrawer<FamilyForm, Family>
        open={drawer.open}
        onClose={drawer.close}
        formKey={drawer.formKey + (drawer.isEdit ? '' : `-${newParentId ?? 'top'}`)}
        title={drawer.isEdit ? t('families.edit') : t('families.new')}
        loading={drawer.loading}
        loadError={drawer.loadError}
        readOnly={!canEdit}
        initialValues={drawer.detail ?? { parentId: newParentId }}
        save={(values) => {
          const body = { name: values.name, parentId: values.parentId }
          return drawer.detail ? families.update(drawer.detail.id, body) : families.create(body)
        }}
        onSaved={() => {
          void archive.refresh()
          drawer.close()
        }}
      >
        {() => (
          <>
            <Form.Item name="name" label={t('fields.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}>
              <Input autoFocus />
            </Form.Item>
            <Form.Item name="parentId" label={t('families.parent')} extra={t('families.parentHelp')}>
              <TreeSelect
                allowClear
                showSearch
                treeNodeFilterProp="title"
                treeDefaultExpandAll
                placeholder={t('families.noParent')}
                loading={parentOptions.isPending}
                treeData={parentOptions.options}
              />
            </Form.Item>
          </>
        )}
      </EntityDrawer>
    </Flex>
  )
}
