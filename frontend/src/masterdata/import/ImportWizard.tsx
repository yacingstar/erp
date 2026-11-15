import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Alert, Button, Card, Flex, Input, Modal, Radio, Result, Steps, Table, Tag, Typography } from 'antd'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { ApiError } from '../../api/client'
import { errorMessage } from '../../i18n/errorMessage'
import { families, IMPORT_REFRESH_KEYS, importFile, templateUrl } from '../api'
import type { ImportReport, ImportRowError, ImportType, OnExisting } from '../types'
import { rowErrorText } from './rowErrorText'

/** Files bigger than this are refused by the server (413 FILE_TOO_LARGE): say so before sending. */
const MAX_FILE_BYTES = 10 * 1024 * 1024

interface ImportWizardProps {
  type: ImportType
  open: boolean
  onClose: () => void
}

/**
 * The import in 3 steps, in a modal:
 *   1. download the template, pick the file (.xlsx / .csv), choose what to do with codes that already exist;
 *   2. preview (nothing is written): counts, new families, the errors row by row;
 *   3. commit (only when there is no error): summary, the list refreshes.
 * All or nothing: the server writes the whole file or nothing. The state is destroyed on close.
 */
export default function ImportWizard({ type, open, onClose }: ImportWizardProps) {
  const { t } = useTranslation()
  return (
    <Modal
      open={open}
      onCancel={onClose}
      title={t(`import.title.${type}`)}
      footer={null}
      width={820}
      destroyOnHidden
      maskClosable={false}
    >
      <WizardBody type={type} onClose={onClose} />
    </Modal>
  )
}

function WizardBody({ type, onClose }: { type: ImportType; onClose: () => void }) {
  const { t } = useTranslation()
  const queryClient = useQueryClient()
  const [step, setStep] = useState(0)
  const [file, setFile] = useState<File | null>(null)
  const [fileError, setFileError] = useState<string | null>(null)
  const [onExisting, setOnExisting] = useState<OnExisting>('error')
  const [report, setReport] = useState<ImportReport | null>(null)
  const [alertText, setAlertText] = useState<string | null>(null)

  const preview = useMutation({
    mutationFn: () => importFile(type, file as File, 'preview', onExisting),
    onSuccess: (result) => {
      setReport(result)
      setAlertText(null)
      setStep(1)
    },
    onError: (error) => setAlertText(errorMessage(t, error)),
  })

  const commit = useMutation({
    mutationFn: () => importFile(type, file as File, 'commit', onExisting),
    onSuccess: (result) => {
      setReport(result)
      setAlertText(null)
      setStep(2)
      // the list of this type (and the families, which an import may have created) show the new rows
      void queryClient.invalidateQueries({ queryKey: IMPORT_REFRESH_KEYS[type] })
      if (type === 'products') void queryClient.invalidateQueries({ queryKey: families.key })
    },
    onError: (error) => {
      // the data changed since the preview: the server answers with a fresh report of the errors
      const fresh = error instanceof ApiError ? (error.details.report as ImportReport | undefined) : undefined
      if (fresh !== undefined) setReport(fresh)
      setAlertText(errorMessage(t, error))
    },
  })

  function chooseFile(chosen: File | null) {
    setReport(null)
    setAlertText(null)
    setFile(null)
    if (chosen === null) return
    const name = chosen.name.toLowerCase()
    if (!name.endsWith('.xlsx') && !name.endsWith('.csv')) {
      setFileError(t('errors.UNSUPPORTED_FORMAT'))
    } else if (chosen.size > MAX_FILE_BYTES) {
      setFileError(t('errors.FILE_TOO_LARGE'))
    } else {
      setFileError(null)
      setFile(chosen)
    }
  }

  return (
    <Flex vertical gap={20}>
      <Steps
        size="small"
        current={step}
        items={[{ title: t('import.step1') }, { title: t('import.step2') }, { title: t('import.step3') }]}
      />

      {alertText !== null && <Alert type="error" showIcon title={alertText} />}

      {step === 0 && (
        <Flex vertical gap={16}>
          <Alert type="warning" showIcon title={t('import.templateWarning')} />
          {(type === 'customers' || type === 'suppliers') && (
            <Alert
              type="info"
              showIcon
              data-testid="opening-columns-help"
              title={t('import.openingColumnsTitle')}
              description={t(type === 'customers' ? 'import.openingColumnsCustomers' : 'import.openingColumnsSuppliers')}
            />
          )}
          <div>
            <Button href={templateUrl(type)} download>
              {t('import.downloadTemplate')}
            </Button>
          </div>

          <div>
            <Typography.Text strong>{t('import.chooseFile')}</Typography.Text>
            <Input
              type="file"
              accept=".xlsx,.csv"
              aria-label={t('import.chooseFile')}
              style={{ marginTop: 8 }}
              onChange={(event) => chooseFile(event.target.files?.[0] ?? null)}
            />
            {fileError !== null && <Typography.Text type="danger">{fileError}</Typography.Text>}
          </div>

          <div>
            <Typography.Text strong>{t('import.onExisting')}</Typography.Text>
            <Radio.Group
              style={{ display: 'block', marginTop: 8 }}
              value={onExisting}
              onChange={(event) => setOnExisting(event.target.value as OnExisting)}
            >
              <Flex vertical gap={4}>
                <Radio value="error">{t('import.onExistingError')}</Radio>
                <Radio value="update">{t('import.onExistingUpdate')}</Radio>
              </Flex>
            </Radio.Group>
            {onExisting === 'update' && (
              <Typography.Paragraph type="secondary" style={{ marginTop: 8, marginBottom: 0 }}>
                {t('import.onExistingUpdateHelp')}
              </Typography.Paragraph>
            )}
          </div>

          <Flex justify="end" gap={8}>
            <Button onClick={onClose}>{t('common.cancel')}</Button>
            <Button type="primary" disabled={file === null} loading={preview.isPending} onClick={() => preview.mutate()}>
              {t('import.analyse')}
            </Button>
          </Flex>
        </Flex>
      )}

      {step === 1 && report !== null && (
        <Flex vertical gap={16}>
          <PreviewReport report={report} />
          <Flex justify="end" gap={8}>
            <Button
              onClick={() => {
                setStep(0)
                setAlertText(null)
              }}
            >
              {t('import.back')}
            </Button>
            <Button
              type="primary"
              disabled={report.errorCount > 0 || report.totalRows === 0}
              loading={commit.isPending}
              onClick={() => commit.mutate()}
            >
              {t('import.commit', { count: report.toCreate + report.toUpdate })}
            </Button>
          </Flex>
        </Flex>
      )}

      {step === 2 && report !== null && (
        <>
          <Result
            status="success"
            title={t('import.doneTitle')}
            subTitle={t('import.doneText', { created: report.toCreate, updated: report.toUpdate })}
            extra={
              report.newFamilies.length > 0 && (
                <Typography.Text type="secondary">
                  {t('import.familiesCreated', { count: report.newFamilies.length })} {report.newFamilies.join(', ')}
                </Typography.Text>
              )
            }
          />
          <Flex justify="end">
            <Button type="primary" onClick={onClose}>
              {t('common.close')}
            </Button>
          </Flex>
        </>
      )}
    </Flex>
  )
}

/** Step 2: the counts, the new families and the table of errors. */
function PreviewReport({ report }: { report: ImportReport }) {
  const { t } = useTranslation()
  return (
    <Flex vertical gap={16}>
      <Flex gap={12} wrap>
        <Counter label={t('import.toCreate')} value={report.toCreate} />
        <Counter label={t('import.toUpdate')} value={report.toUpdate} />
        <Counter label={t('import.rowsWithErrors')} value={report.rowsWithErrors} danger={report.rowsWithErrors > 0} />
      </Flex>

      {report.newFamilies.length > 0 && (
        <div>
          <Typography.Text strong>{t('import.newFamilies', { count: report.newFamilies.length })}</Typography.Text>
          <Flex wrap gap={4} style={{ marginTop: 8 }}>
            {report.newFamilies.map((name) => (
              <Tag key={name}>{name}</Tag>
            ))}
          </Flex>
        </div>
      )}

      {report.errorCount === 0 ? (
        <Alert
          type={report.totalRows === 0 ? 'warning' : 'success'}
          showIcon
          title={t(report.totalRows === 0 ? 'import.noRows' : 'import.noErrors')}
        />
      ) : (
        <>
          <Alert
            type="error"
            showIcon
            title={t('import.hasErrors', { count: report.errorCount, rows: report.rowsWithErrors })}
          />
          {report.errorsTruncated && (
            <Alert
              type="warning"
              showIcon
              title={t('import.truncated', { shown: report.errors.length, total: report.errorCount })}
            />
          )}
          <ErrorTable errors={report.errors} />
        </>
      )}
    </Flex>
  )
}

function Counter({ label, value, danger }: { label: string; value: number; danger?: boolean }) {
  return (
    <Card size="small" style={{ minWidth: 150 }}>
      <Typography.Text type="secondary">{label}</Typography.Text>
      <div>
        <Typography.Text strong type={danger ? 'danger' : undefined} style={{ fontSize: 24 }}>
          {value}
        </Typography.Text>
      </div>
    </Card>
  )
}

function ErrorTable({ errors }: { errors: ImportRowError[] }) {
  const { t } = useTranslation()
  return (
    <Table<ImportRowError>
      size="small"
      rowKey={(error) => `${error.row}-${error.column}-${error.code}`}
      dataSource={errors}
      pagination={{ pageSize: 10, hideOnSinglePage: true, showSizeChanger: false }}
      scroll={{ x: 'max-content' }}
      columns={[
        { key: 'row', title: t('import.colRow'), dataIndex: 'row', width: 90 },
        { key: 'column', title: t('import.colColumn'), dataIndex: 'column', width: 200 },
        { key: 'message', title: t('import.colMessage'), render: (_value, error) => rowErrorText(t, error) },
      ]}
    />
  )
}
