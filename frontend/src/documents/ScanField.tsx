import { Alert, Button, Flex, Input, List, Modal, Spin, type InputRef } from 'antd'
import { useImperativeHandle, useRef, useState, type Ref } from 'react'
import { useTranslation } from 'react-i18next'
import { errorMessage } from '../i18n/errorMessage'
import { lookupProducts } from './productLookup'
import type { ProductLookupResult } from './types'

export interface ScanFieldHandle {
  focus: () => void
}

export interface ScanFieldProps {
  /**
   * a product was found (one result, or the one the user picked among several). May be async (e.g. it fetches a
   * default price first): the next queued code waits for it, so lines are added in the order they were scanned.
   */
  onProduct: (result: ProductLookupResult) => void | Promise<void>
  disabled?: boolean
  /** lets the editor put the focus back here (after the last cell of the last line) */
  ref?: Ref<ScanFieldHandle>
  /** sales: the customer's price level (the lookup answers that level's price) */
  priceLevelId?: number | null
  /** 'large': the counter screen */
  size?: 'large' | 'middle'
  autoFocus?: boolean
}

/**
 * "Scanner / code": a barcode scanner is a keyboard that types the code and presses Enter. On Enter the text is
 * looked up (exact code / barcode / packaging barcode first, then name): one result → onProduct at once (the
 * editor adds a line, or +1 on the last line if it is the same product and packaging); several → a short list
 * to pick from; none → a message. The field is emptied and keeps the focus, ready for the next scan.
 */
export function ScanField({ onProduct, disabled, ref, priceLevelId, size, autoFocus }: ScanFieldProps) {
  const { t } = useTranslation()
  const input = useRef<InputRef>(null)
  const [text, setText] = useState('')
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<string | null>(null)
  const [choices, setChoices] = useState<ProductLookupResult[] | null>(null)

  useImperativeHandle(ref, () => ({ focus: () => input.current?.focus() }), [])

  // A scanner can send the next code before the previous lookup answered: codes are queued, never dropped,
  // and handled in the order they were scanned.
  const queue = useRef<Promise<void>>(Promise.resolve())

  function search() {
    const q = text.trim()
    if (q === '') return
    setText('')
    queue.current = queue.current.then(() => find(q))
  }

  async function find(q: string) {
    setBusy(true)
    setProblem(null)
    try {
      const results = await lookupProducts(q, undefined, priceLevelId)
      if (results.length === 0) {
        setProblem(t('documents.scan.notFound', { q }))
      } else if (results.length === 1 || results[0].matchedBy !== 'NAME') {
        // one result, or exact matches first (a code / barcode is unique): take the first
        await onProduct(results[0])
      } else {
        setChoices(results)
      }
    } catch (error) {
      setProblem(errorMessage(t, error))
    } finally {
      setBusy(false)
      input.current?.focus()
    }
  }

  function pick(result: ProductLookupResult) {
    setChoices(null)
    void onProduct(result)
    input.current?.focus()
  }

  return (
    <Flex vertical gap={4} style={{ flex: 1, minWidth: 260 }}>
      <Input.Search
        ref={input}
        aria-label={t('documents.scan.label')}
        placeholder={t('documents.scan.placeholder')}
        value={text}
        disabled={disabled}
        size={size}
        autoFocus={autoFocus}
        // always a suffix: antd wraps the input only when there is one, toggling it would re-create the input (focus lost)
        suffix={<span style={{ display: 'inline-flex', width: 16 }}>{busy && <Spin size="small" />}</span>}
        enterButton={t('documents.scan.add')}
        onChange={(event) => setText(event.target.value)}
        onSearch={search}
        autoComplete="off"
      />
      {problem !== null && <Alert type="warning" showIcon title={problem} closable onClose={() => setProblem(null)} />}
      <Modal
        open={choices !== null}
        title={t('documents.scan.choose')}
        footer={<Button onClick={() => setChoices(null)}>{t('common.cancel')}</Button>}
        onCancel={() => setChoices(null)}
      >
        <List
          dataSource={choices ?? []}
          renderItem={(item) => (
            <List.Item
              key={`${item.productId}:${item.packaging?.id ?? ''}`}
              actions={[
                <Button key="pick" type="link" onClick={() => pick(item)}>
                  {t('documents.scan.pick')}
                </Button>,
              ]}
            >
              {item.code} — {item.nameFr}
              {item.packaging !== null ? ` (${item.packaging.name})` : ''}
            </List.Item>
          )}
        />
      </Modal>
    </Flex>
  )
}
