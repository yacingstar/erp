import { useEffect, useState } from 'react'
import { Button, Card, ConfigProvider, DatePicker, Input, Layout, Segmented, Typography } from 'antd'
import arEG from 'antd/locale/ar_EG'
import frFR from 'antd/locale/fr_FR'

type Lang = 'fr' | 'ar'

const texts = {
  fr: {
    title: 'Bienvenue',
    sentence: 'Ceci est une page de test pour le français et l’arabe (RTL).',
    inputPlaceholder: 'Nom du client',
    datePlaceholder: 'Choisir une date',
    button: 'Enregistrer',
  },
  ar: {
    title: 'مرحباً',
    sentence: 'هذه صفحة تجريبية للغتين الفرنسية والعربية (من اليمين إلى اليسار).',
    inputPlaceholder: 'اسم الزبون',
    datePlaceholder: 'اختر تاريخاً',
    button: 'حفظ',
  },
} as const

function App() {
  const [lang, setLang] = useState<Lang>('fr')
  const direction = lang === 'ar' ? 'rtl' : 'ltr'
  const t = texts[lang]

  useEffect(() => {
    document.documentElement.lang = lang
    document.documentElement.dir = direction
  }, [lang, direction])

  return (
    <ConfigProvider locale={lang === 'ar' ? arEG : frFR} direction={direction}>
      <Layout style={{ minHeight: '100vh' }}>
        <Layout.Header style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <Typography.Title level={3} style={{ color: '#fff', margin: 0 }}>
            ERP
          </Typography.Title>
          <Segmented<Lang>
            value={lang}
            onChange={setLang}
            options={[
              { label: 'FR', value: 'fr' },
              { label: 'AR', value: 'ar' },
            ]}
          />
        </Layout.Header>
        <Layout.Content style={{ padding: 24 }}>
          <Card title={t.title} style={{ maxWidth: 480 }}>
            <Typography.Paragraph>{t.sentence}</Typography.Paragraph>
            <Input placeholder={t.inputPlaceholder} style={{ marginBottom: 12 }} />
            <DatePicker placeholder={t.datePlaceholder} style={{ width: '100%', marginBottom: 12 }} />
            <Button type="primary">{t.button}</Button>
          </Card>
        </Layout.Content>
      </Layout>
    </ConfigProvider>
  )
}

export default App
