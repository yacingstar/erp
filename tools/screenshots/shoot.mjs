#!/usr/bin/env node
/**
 * README screenshots, taken from a RUNNING dev stack through the real UI (dev-only tool).
 *
 *   cd tools/screenshots && npm install
 *   node shoot.mjs --base-url http://localhost:5173 --login 0550000030 --password <pwd> [--lang en]
 *
 * Options (or env variables):
 *   --base-url      SHOOT_BASE_URL      default http://localhost:5173
 *   --login         SHOOT_LOGIN         phone or email of the owner of the demo tenant
 *   --password      SHOOT_PASSWORD      never written anywhere by this script
 *   --browser-path  SHOOT_BROWSER_PATH  another Chromium-based browser (default: the installed Microsoft Edge)
 *   --lang          SHOOT_LANG          fr | en | ar, default en: the language of the shots (file names end in -<lang>)
 *   --out           default <repo>/docs/screenshots
 *
 * Shots: dashboard, invoice, products, statement, counter in --lang ("<name>-<lang>.png"), plus the dashboard in the
 * two other languages (dashboard-fr.png / dashboard-ar.png / dashboard-en.png), through the app's own language switch.
 * The texts the script looks for (search placeholders, dialog titles) come from the app's json files of that language.
 *
 * Browser: playwright-core drives a browser already installed on the machine; it never downloads one.
 *  - Microsoft Edge (found in Program Files): normal Playwright launch, channel "msedge".
 *  - Another Chromium browser (--browser-path, e.g. Vivaldi): some of them do not accept Playwright's own launch, so
 *    the script starts it itself with a temporary profile and a debugging port, connects over CDP and drives its
 *    first tab; the scale factor comes from --force-device-scale-factor, the viewport from the window size.
 *
 * Read-only: every API call other than GET is aborted, except login, company selection and the user's language
 * preference (the language switch saves it; at the end the script switches back to French, the default). The
 * counter-sale basket lives only in the page: no sale is ever sent.
 */
import { spawn } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright-core'

const HERE = dirname(fileURLToPath(import.meta.url))
const EDGE_PATHS = [
  'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
  'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
]
const WIDTH = 1440
const HEIGHT = 900
const INVOICE_WIDTH = 1700 // the lines table of an invoice (up to « Marge ») does not fit in WIDTH
const SCALE = 2
const CDP_PORT = 9339
const INVOICE_NUMBER = 'FA-2026-00001'
const STATEMENT_CUSTOMER = 'C006'
const COUNTER_PRODUCTS = ['HUI-001', 'CAF-001']
const ALLOWED_WRITES = [/\/api\/auth\/login$/, /\/api\/auth\/select-company$/, /\/api\/auth\/me\/language$/]

// ---------- options ----------
function parseArgs(argv) {
  const out = {}
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i]
    if (!arg.startsWith('--')) throw new Error(`Unexpected argument: ${arg}`)
    const eq = arg.indexOf('=')
    if (eq > 0) out[arg.slice(2, eq)] = arg.slice(eq + 1)
    else out[arg.slice(2)] = argv[++i]
  }
  return out
}
const args = parseArgs(process.argv.slice(2))
const baseUrl = (args['base-url'] ?? process.env.SHOOT_BASE_URL ?? 'http://localhost:5173').replace(/\/$/, '')
const login = args.login ?? process.env.SHOOT_LOGIN
const password = args.password ?? process.env.SHOOT_PASSWORD
const outDir = resolve(args.out ?? join(HERE, '..', '..', 'docs', 'screenshots'))
const LANGS = ['fr', 'en', 'ar']
const lang = args.lang ?? process.env.SHOOT_LANG ?? 'en'
if (!LANGS.includes(lang)) {
  console.error(`--lang must be one of ${LANGS.join(', ')}`)
  process.exit(2)
}
/** The app's own texts, per language (frontend/src/i18n/<lang>.json). */
const TEXTS = Object.fromEntries(
  LANGS.map((l) => [l, JSON.parse(readFileSync(join(HERE, '..', '..', 'frontend', 'src', 'i18n', `${l}.json`), 'utf8'))]),
)
const text = TEXTS[lang]
if (!login || !password) {
  console.error('Usage: node shoot.mjs --base-url http://localhost:5173 --login <phone> --password <pwd>')
  process.exit(2)
}
const customBrowser = args['browser-path'] ?? process.env.SHOOT_BROWSER_PATH
const edge = EDGE_PATHS.find((p) => existsSync(p))
if (customBrowser ? !existsSync(customBrowser) : !edge) {
  console.error(
    (customBrowser ? `Browser not found: ${customBrowser}` : 'Microsoft Edge not found in:\n  ' + EDGE_PATHS.join('\n  ')) +
      '\nGive a Chromium-based browser with --browser-path.',
  )
  process.exit(2)
}

const log = (...m) => console.log('[shoot]', ...m)

// ---------- browser: a "session" = page + viewport + capture, whatever the browser ----------
async function openEdge() {
  const browser = await chromium.launch({ channel: 'msedge', headless: true })
  const context = await browser.newContext({
    viewport: { width: WIDTH, height: HEIGHT },
    deviceScaleFactor: SCALE,
    colorScheme: 'light',
    locale: 'fr-FR',
    timezoneId: 'Africa/Algiers',
  })
  const page = await context.newPage()
  return {
    context,
    page,
    setSize: (width, height) => page.setViewportSize({ width, height }),
    capture: (file) => page.screenshot({ path: file, animations: 'disabled' }),
    close: () => browser.close(),
  }
}

async function openOtherChromium(executable) {
  const profile = mkdtempSync(join(tmpdir(), 'erp-shoot-'))
  const proc = spawn(
    executable,
    [
      '--headless=new',
      `--remote-debugging-port=${CDP_PORT}`,
      `--user-data-dir=${profile}`,
      '--no-first-run',
      '--hide-scrollbars',
      `--force-device-scale-factor=${SCALE}`,
      `--window-size=${WIDTH},${HEIGHT}`,
      'about:blank',
    ],
    { stdio: 'ignore' },
  )
  // connect only once the browser has opened its first tab (Playwright sees the tabs present at connection)
  let ready = false
  for (let attempt = 0; attempt < 60 && !ready; attempt++) {
    await new Promise((r) => setTimeout(r, 500))
    const targets = await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`).then((r) => r.json()).catch(() => [])
    ready = targets.some((t) => t.type === 'page')
  }
  await new Promise((r) => setTimeout(r, 3000)) // connecting while the browser still starts up loses its tabs
  let browser
  for (let attempt = 0; attempt < 30 && browser === undefined; attempt++) {
    await new Promise((r) => setTimeout(r, 500))
    browser = await chromium.connectOverCDP(`http://127.0.0.1:${CDP_PORT}`, { timeout: 5_000 }).catch(() => undefined)
  }
  if (browser === undefined) throw new Error(`Could not connect to ${executable} on port ${CDP_PORT}`)
  const context = browser.contexts()[0]
  // these browsers may refuse new tabs from Playwright: use the tab they opened themselves
  let page = context.pages()[0]
  for (let attempt = 0; attempt < 60 && page === undefined; attempt++) {
    await new Promise((r) => setTimeout(r, 250))
    page = context.pages()[0]
  }
  if (page === undefined) throw new Error('The browser opened no tab')
  // The scale factor is the browser's own (--force-device-scale-factor): a CDP metrics override renders tiled images
  // in some headless builds. The viewport size is set through the window size, minus the window frame measured here.
  const cdp = await context.newCDPSession(page)
  const { windowId } = await cdp.send('Browser.getWindowForTarget')
  const metrics = async (width, height) => {
    for (let attempt = 0; attempt < 5; attempt++) {
      const [w, h] = await page.evaluate(() => [innerWidth, innerHeight])
      if (w === width && h === height) return
      const { bounds } = await cdp.send('Browser.getWindowBounds', { windowId })
      await cdp.send('Browser.setWindowBounds', {
        windowId,
        bounds: { width: bounds.width + width - w, height: bounds.height + height - h },
      })
      await page.waitForTimeout(400)
    }
    const [w, h] = await page.evaluate(() => [innerWidth, innerHeight])
    throw new Error(`Viewport is ${w} x ${h}, wanted ${width} x ${height}`)
  }
  let current = [WIDTH, HEIGHT]
  await page.goto('about:blank')
  await metrics(...current)
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: 'light' }] })
  await cdp.send('Emulation.setTimezoneOverride', { timezoneId: 'Africa/Algiers' })
  return {
    context,
    page,
    setSize: async (width, height) => {
      current = [width, height]
      await metrics(width, height)
    },
    capture: async (file) => {
      await metrics(...current) // the browser may change its window size on its own (first navigation)
      const { data } = await cdp.send('Page.captureScreenshot', { format: 'png' })
      writeFileSync(file, Buffer.from(data, 'base64'))
    },
    close: async () => {
      await browser.close().catch(() => {})
      if (proc.exitCode === null) {
        const exited = new Promise((r) => proc.once('exit', r))
        proc.kill()
        await Promise.race([exited, new Promise((r) => setTimeout(r, 5000))])
      }
      await new Promise((r) => setTimeout(r, 1000)) // child processes release the profile files
      rmSync(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 })
    },
  }
}

// ---------- helpers ----------
/** Data loaded: no request in flight, no antd spinner / skeleton, fonts ready, animations settled. */
async function settle(page) {
  await page.waitForLoadState('networkidle')
  await page.waitForFunction(
    () => !document.querySelector('.ant-spin-spinning, .ant-skeleton-active'),
    undefined,
    { timeout: 30_000 },
  )
  await page.evaluate(() => document.fonts.ready)
  await page.waitForTimeout(1000) // chart and tag animations
}

/** Fails on any visible error alert or Vite error overlay, so a broken screen is never saved. */
async function assertClean(page, name) {
  if ((await page.locator('vite-error-overlay').count()) > 0) throw new Error(`${name}: Vite error overlay`)
  const errors = page.locator('.ant-alert-error:visible, .ant-message-error:visible, .ant-result-error:visible')
  if ((await errors.count()) > 0) throw new Error(`${name}: error shown: ${await errors.first().innerText()}`)
}

async function shoot(session, name) {
  await settle(session.page)
  await assertClean(session.page, name)
  await session.page.mouse.move(1, 1) // no hover state
  const file = join(outDir, name)
  await session.capture(file)
  log(`${basename(file)}  ${statSync(file).size} bytes`)
}

async function apiGet(page, path) {
  const response = await page.request.get(`${baseUrl}/api${path}`)
  if (!response.ok()) throw new Error(`GET ${path}: HTTP ${response.status()}`)
  return response.json()
}

/** Clicks the app's language switch (its label in that language: Français / English / العربية). */
async function switchLanguage(page, to) {
  if ((await page.evaluate(() => document.documentElement.lang)) === to) return
  await page.locator('.ant-segmented-item').filter({ hasText: TEXTS[to].language[to] }).first().click()
  await page.waitForFunction((l) => document.documentElement.lang === l, to)
  if ((await page.evaluate(() => document.documentElement.dir)) !== (to === 'ar' ? 'rtl' : 'ltr')) {
    throw new Error(`${to}: wrong text direction`)
  }
  await settle(page)
}

// ---------- run ----------
mkdirSync(outDir, { recursive: true })
log(`browser: ${customBrowser ?? edge}`)
const session = customBrowser ? await openOtherChromium(customBrowser) : await openEdge()
const { context, page } = session
try {
  // read-only guard
  await context.route('**/api/**', (route) => {
    const request = route.request()
    if (request.method() === 'GET' || ALLOWED_WRITES.some((re) => re.test(new URL(request.url()).pathname))) {
      return route.continue()
    }
    log(`BLOCKED ${request.method()} ${request.url()}`)
    return route.abort('blockedbyclient')
  })

  // login through the real login page, in --lang (the login page reads its language from localStorage; the login
  // saves it as the user's language: the script switches back to French, the default, at the end)
  await page.goto(`${baseUrl}/login`)
  await page.evaluate((l) => localStorage.setItem('erp.language', l), lang)
  await page.reload()
  await page.locator('input[autocomplete="username"]').fill(login)
  await page.locator('input[autocomplete="current-password"]').fill(password)
  await page.locator('button[type="submit"]').click()
  await page.waitForURL(/\/(app|select-company|choose-password)/, { timeout: 30_000 })
  if (page.url().includes('/choose-password')) throw new Error('The account must choose a new password first: do it once by hand.')
  if (page.url().includes('/select-company')) {
    log('selecting the company')
    await page.locator('.ant-card .ant-btn-lg').first().click()
    await page.waitForURL(/\/app/)
  }
  const me = await apiGet(page, '/auth/me')
  log(`logged in, company: ${me.currentCompany?.tradeName ?? me.currentCompany?.legalName}`)

  // 1. the dashboard in the three languages (the app's own switch), --lang last
  await page.goto(`${baseUrl}/app`)
  await settle(page)
  for (const l of [...LANGS.filter((x) => x !== lang), lang]) {
    await switchLanguage(page, l)
    await shoot(session, `dashboard-${l}.png`)
  }

  // 3. the validated invoice, opened from the invoice list
  await page.goto(`${baseUrl}/app/sales/invoices`)
  await settle(page)
  const search = page.getByPlaceholder(text.sales.searchPlaceholder)
  await search.fill(INVOICE_NUMBER)
  await search.press('Enter')
  const row = page.locator('.ant-table-row').filter({ hasText: INVOICE_NUMBER }).first()
  await row.waitFor()
  await settle(page)
  await row.click()
  await page.waitForURL(/\/app\/sales\/invoices\/\d+/)
  await session.setSize(INVOICE_WIDTH, HEIGHT) // wider first: the page height depends on the width
  await settle(page)
  // tall enough for header, all lines and the totals: the page's own height
  const fullHeight = await page.evaluate(() => Math.ceil(document.documentElement.scrollHeight))
  await session.setSize(INVOICE_WIDTH, Math.max(HEIGHT, fullHeight))
  await page.evaluate(() => window.scrollTo(0, 0))
  await shoot(session, `invoice-${lang}.png`)
  await session.setSize(WIDTH, HEIGHT)

  // 4. products
  await page.goto(`${baseUrl}/app/masterdata/products`)
  await page.locator('.ant-table-row').first().waitFor()
  await shoot(session, `products-${lang}.png`)

  // 5. statement of C006
  const customers = await apiGet(page, `/masterdata/customers?q=${STATEMENT_CUSTOMER}&page=0&size=20`)
  const customer = customers.items.find((c) => c.code === STATEMENT_CUSTOMER)
  if (!customer) throw new Error(`customer ${STATEMENT_CUSTOMER} not found`)
  await page.goto(`${baseUrl}/app/payments/statements?partnerType=CUSTOMER&partnerId=${customer.id}`)
  await page.locator('[data-testid="statement-closing"]').filter({ hasText: /\d/ }).waitFor()
  await shoot(session, `statement-${lang}.png`)

  // 6. counter sale with 2 products in the basket (never validated: F9 is never pressed, POSTs are blocked)
  await page.goto(`${baseUrl}/app/sales/counter`)
  await settle(page)
  const depotDialog = page.locator('.ant-modal').filter({ hasText: text.sales.counter.chooseDepot })
  if (await depotDialog.isVisible()) {
    log('choosing the depot (stored in this browser profile only)')
    // the depot whose cash box has an OPEN session (else the screen shows « Caisse fermée »; opening one = a write)
    const boxes = await apiGet(page, '/treasury/cash-accounts')
    const open = boxes.find((b) => b.openSession !== undefined && b.openSession !== null)
    if (!open) throw new Error('No cash box has an open session: the counter screen would show « Caisse fermée »')
    await depotDialog.locator('.ant-select').click()
    await page.locator('.ant-select-dropdown .ant-select-item-option').filter({ hasText: `${open.depotCode} — ` }).click()
    await settle(page)
  }
  const scan = page.getByPlaceholder(text.documents.scan.placeholder)
  for (const [index, code] of COUNTER_PRODUCTS.entries()) {
    await scan.fill(code)
    await scan.press('Enter')
    await page.waitForFunction((n) => document.querySelectorAll('.ant-table-row').length >= n, index + 1)
  }
  await shoot(session, `counter-${lang}.png`)

  // back to French, the default (the login and the switch saved --lang as the account's language)
  await page.goto(`${baseUrl}/app`)
  await settle(page)
  await switchLanguage(page, 'fr')
} finally {
  await session.close()
}
