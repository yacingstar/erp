#!/usr/bin/env node
// Demo data for a FRESHLY onboarded tenant, created through the REAL REST API (the endpoints the SPA calls), so
// every business rule runs: stock moves, CMUP, gapless numbering, balances, permissions. No dependency: Node's
// built-in fetch only.
//
//   node tools/seed-demo/seed.mjs --base-url http://localhost:8080 --login 0550000001 --password <pwd>
//        [--new-password <pwd>]   needed only if the API asks this user to change a temporary password first
//
// It refuses to run when the tenant already has products (it is meant for a fresh demo tenant only).
// Deterministic: a fixed random seed. Document dates are spread over the 90 days before TODAY (so the data is the
// same at every run, shifted to the day it runs). Counter sales and cash sessions are always today (the API takes
// the date of a counter sale from the clock).
// Exit 0 = done; 1 = refused or an API error (the error code and message are printed); 2 = wrong options.

import { parseArgs } from 'node:util'
import {
  BANKS, BLIDA_DEPOT, CENTRAL_DEPOT, COMPANY, CUSTOMERS, FAMILIES, PRODUCTS, STAMP_DUTY, SUPPLIERS, USERS,
} from './data.mjs'

// ---------- options ----------

let options
try {
  options = parseArgs({
    options: {
      'base-url': { type: 'string', default: 'http://localhost:8080' },
      login: { type: 'string' },
      password: { type: 'string' },
      'new-password': { type: 'string' },
    },
  }).values
} catch (error) {
  console.error(error.message)
  process.exit(2)
}
if (!options.login || !options.password) {
  console.error('Usage: node tools/seed-demo/seed.mjs --base-url http://localhost:8080 --login <phone> --password <pwd>'
    + ' [--new-password <pwd>]')
  process.exit(2)
}
const BASE_URL = options['base-url'].replace(/\/+$/, '') + '/api'

// ---------- HTTP client: same behaviour as frontend/src/api/client.ts ----------
// Node has no browser cookie store, so a tiny cookie jar keeps the SESSION and XSRF-TOKEN cookies.

class ApiError extends Error {
  constructor(status, code, message, details = {}) {
    super(message)
    this.status = status
    this.code = code
    this.details = details
  }
}

const cookies = new Map()

function keepCookies(response) {
  for (const header of response.headers.getSetCookie()) {
    const [pair, ...attributes] = header.split(';')
    const at = pair.indexOf('=')
    const name = pair.slice(0, at).trim()
    const value = pair.slice(at + 1).trim()
    const expired = attributes.some((a) => /^\s*max-age\s*=\s*0\s*$/i.test(a))
    if (expired || value === '') cookies.delete(name)
    else cookies.set(name, value)
  }
}

let csrfToken = null // { headerName, token }: fetched once, refreshed after login and on 403 CSRF_INVALID

async function refreshCsrf() {
  csrfToken = null
  csrfToken = await request('GET', '/auth/csrf')
  return csrfToken
}

async function send(method, path, body) {
  const headers = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    const csrf = csrfToken ?? (await refreshCsrf())
    headers[csrf.headerName] = csrf.token
  }
  if (cookies.size > 0) headers.Cookie = [...cookies].map(([k, v]) => `${k}=${v}`).join('; ')
  let response
  try {
    response = await fetch(BASE_URL + path, {
      method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch (error) {
    throw new ApiError(0, 'NETWORK_ERROR', `Network error (${error.cause?.code ?? error.message}) on ${BASE_URL}`)
  }
  keepCookies(response)
  return response
}

async function toApiError(response) {
  const text = await response.text()
  try {
    const parsed = JSON.parse(text)
    if (parsed && typeof parsed.code === 'string') {
      return new ApiError(response.status, parsed.code, parsed.message ?? parsed.code, parsed.details ?? {})
    }
  } catch {
    // not our JSON error
  }
  return new ApiError(response.status, 'HTTP_ERROR', `HTTP ${response.status}`,
    { reference: response.headers.get('X-Request-Id') })
}

let requestCount = 0

async function request(method, path, body) {
  requestCount++
  let response = await send(method, path, body)
  if (response.status === 403 && method !== 'GET') {
    const error = await toApiError(response)
    if (error.code !== 'CSRF_INVALID') throw withCall(error, method, path, body)
    await refreshCsrf() // token expired / replaced: get a new one and retry once
    response = await send(method, path, body)
  }
  if (response.ok) {
    const text = response.status === 204 ? '' : await response.text()
    return text === '' ? undefined : JSON.parse(text)
  }
  throw withCall(await toApiError(response), method, path, body)
}

function withCall(error, method, path, body) {
  error.call = `${method} /api${path}`
  error.body = body
  return error
}

const api = {
  get: (path) => request('GET', path),
  post: (path, body) => request('POST', path, body),
  put: (path, body) => request('PUT', path, body),
  delete: (path) => request('DELETE', path),
}

/** A list endpoint answers an array or a page {items, ...}. */
const itemsOf = (result) => (Array.isArray(result) ? result : result.items)

// ---------- deterministic random ----------

const SEED = 30_2026
let state = SEED >>> 0
function random() { // mulberry32
  state = (state + 0x6d2b79f5) >>> 0
  let t = state
  t = Math.imul(t ^ (t >>> 15), t | 1)
  t ^= t + Math.imul(t ^ (t >>> 7), t | 61)
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296
}
const int = (min, max) => min + Math.floor(random() * (max - min + 1))
const chance = (p) => random() < p
const pick = (list) => list[Math.floor(random() * list.length)]
function shuffled(list) {
  const copy = [...list]
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]]
  }
  return copy
}
const round2 = (x) => Math.round(x * 100) / 100

// ---------- dates (Algiers) ----------

const DAYS = 90 // day 0 = 90 days ago, day 90 = today
const TODAY = new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Algiers' }).format(new Date()) // YYYY-MM-DD
function addDays(iso, days) {
  const d = new Date(`${iso}T00:00:00Z`)
  d.setUTCDate(d.getUTCDate() + days)
  return d.toISOString().slice(0, 10)
}
const dateOf = (day) => addDays(TODAY, day - DAYS)
const isFriday = (day) => new Date(`${dateOf(day)}T00:00:00Z`).getUTCDay() === 5

// ---------- counts for the summary ----------

const counts = {}
const count = (kind, n = 1) => { counts[kind] = (counts[kind] ?? 0) + n }

function log(message) {
  console.log(`[${((Date.now() - started) / 1000).toFixed(1).padStart(6)}s] ${message}`)
}

// ---------- the agenda: tasks per day, run in date order ----------

const agenda = new Map() // day -> [async () => {}]
function at(day, task) {
  if (day > DAYS) return false // would be in the future: not done
  if (!agenda.has(day)) agenda.set(day, [])
  agenda.get(day).push(task)
  return true
}

// ---------- state kept by the script ----------

const ctx = {
  company: null, centralDepot: null, blidaDepot: null, cashAccount: null, bankAccount: null, ccpAccount: null,
  taxRates: {}, units: {}, levels: {}, families: {}, products: [], customers: [], suppliers: {}, counter: null,
}
const stock = new Map() // depotId -> Map(productId -> qty in base units), mirror of what the API holds
function qty(depotId, productId) { return stock.get(depotId)?.get(productId) ?? 0 }
function move(depotId, productId, delta) {
  if (!stock.has(depotId)) stock.set(depotId, new Map())
  stock.get(depotId).set(productId, round2(qty(depotId, productId) + delta))
}

const invoices = [] // sales invoices to pay: {id, number, customer, date, dueDate, ttc, remaining}
const openDeliveries = [] // validated, not invoiced: {id, customer, depotId}
const cheques = [] // received cheques IN_HAND: {id, day, customer}
let lotSeq = 0
let chequeSeq = 0

// ============================================================================================================
// 1. login (+ forced password change), guard
// ============================================================================================================

async function login() {
  await refreshCsrf()
  let me = await api.post('/auth/login', { login: options.login, password: options.password, language: 'fr' })
  await refreshCsrf() // the server issued a new CSRF token with the new session
  if (me.user.mustChangePassword) {
    if (!options['new-password']) {
      fail('This user must change the temporary password first: run again with --new-password <new password>.')
    }
    await api.post('/auth/change-password', { currentPassword: options.password, newPassword: options['new-password'] })
    log('Temporary password changed (use --new-password value from now on).')
    me = await api.get('/auth/me')
  }
  if (me.currentCompany === null) {
    me = await api.post('/auth/select-company', { companyId: me.companies[0].id })
  }
  if (!me.user.owner) fail('Log in as the tenant OWNER: the script creates settings, users, master data and documents.')
  log(`Logged in as ${me.user.fullName} — tenant "${me.tenant.name}", company "${me.currentCompany.legalName}".`)
  return me
}

async function guardFreshTenant() {
  const page = await api.get('/masterdata/products?status=all&page=0&size=1')
  if (page.totalItems > 0) {
    fail(`This tenant already has ${page.totalItems} product(s): the demo script only runs on a FRESH demo tenant `
      + '(onboard a new one with onboard-tenant). Nothing was changed.')
  }
}

// ============================================================================================================
// 2. settings: company, stamp duty, depots, treasury accounts, users
// ============================================================================================================

async function settings(me) {
  const company = await api.get('/settings/company')
  ctx.company = await api.put('/settings/company', {
    ...company, ...COMPANY, id: undefined, currency: undefined, updatedAt: undefined, hasLogo: undefined,
  })
  count('company settings')
  for (const bracket of STAMP_DUTY) {
    await api.post('/settings/stamp-duty-brackets', bracket)
    count('stamp duty brackets')
  }

  const depots = itemsOf(await api.get('/settings/depots'))
  const main = depots.find((d) => d.code === me.depots[0].code) ?? depots[0]
  ctx.centralDepot = await api.put(`/settings/depots/${main.id}`, { code: main.code, ...CENTRAL_DEPOT })
  ctx.blidaDepot = await api.post('/settings/depots', BLIDA_DEPOT)
  count('depots', 2)

  const accounts = itemsOf(await api.get('/treasury/accounts'))
  ctx.cashAccount = accounts.find((a) => a.kind === 'CASH' && a.depotId === ctx.centralDepot.id)
  await api.post('/treasury/accounts', { code: 'CAISSE-BLI', name: 'Caisse Blida', kind: 'CASH', depotId: ctx.blidaDepot.id })
  ctx.bankAccount = await api.post('/treasury/accounts', {
    code: 'BQ-DEMO', name: 'Banque Démo — compte courant', kind: 'BANK', bankName: 'Banque Démo',
    accountNumber: '00799999000000123456',
  })
  ctx.ccpAccount = await api.post('/treasury/accounts', {
    code: 'CCP', name: 'Compte CCP', kind: 'CCP', accountNumber: '0000099999 clé 99',
  })
  count('treasury accounts', 3)
  await api.post('/treasury/movements', {
    accountId: ctx.bankAccount.id, kind: 'OTHER_IN', amount: 12000000, label: 'Apport des associés (démo)',
  })
  count('treasury movements')

  const userOptions = await api.get('/settings/users/options')
  for (const u of USERS) {
    const role = userOptions.roles.find((r) => r.name === u.role)
    if (!role) fail(`Role "${u.role}" not found (system roles: ${userOptions.roles.map((r) => r.name).join(', ')}).`)
    u.phone = `0770${String(me.tenant.id).padStart(4, '0')}${u.phoneSuffix}`
    const created = await api.post('/settings/users', {
      fullName: u.fullName, phone: u.phone, email: null, language: 'fr', owner: false,
    })
    await api.post(`/settings/users/${created.user.id}/accesses`, {
      companyId: me.currentCompany.id, depotId: u.depot === 'BLI' ? ctx.blidaDepot.id : null, roleId: role.id,
    })
    u.temporaryPassword = created.temporaryPassword
    count('users')
  }
  log('Settings done: company, stamp duty, 2 depots, treasury accounts, 2 users.')
}

// ============================================================================================================
// 3. master data
// ============================================================================================================

function ean13(body12) {
  const digits = body12.split('').map(Number)
  const sum = digits.reduce((s, d, i) => s + d * (i % 2 === 0 ? 1 : 3), 0)
  return body12 + ((10 - (sum % 10)) % 10)
}

async function masterData() {
  for (const t of itemsOf(await api.get('/masterdata/tax-rates'))) ctx.taxRates[t.code] = t
  for (const u of itemsOf(await api.get('/masterdata/units'))) ctx.units[u.code] = u
  for (const l of itemsOf(await api.get('/masterdata/price-levels'))) ctx.levels[l.name] = l

  for (const f of FAMILIES) {
    ctx.families[f.key] = { ...f, id: (await api.post('/masterdata/families', { name: f.name })).id }
    count('product families')
  }

  const perFamily = {}
  for (const [familyKey, nameFr, nameAr, perCarton, cost, flag] of PRODUCTS) {
    const family = ctx.families[familyKey]
    perFamily[familyKey] = (perFamily[familyKey] ?? 0) + 1
    const code = `${familyKey}-${String(perFamily[familyKey]).padStart(3, '0')}`
    const seq = ctx.products.length + 1
    const tracked = flag === 'L'
    const low = flag === 'low'
    const minStock = low ? perCarton * 20 : perCarton === 1 ? 40 : perCarton * 4
    const product = await api.post('/masterdata/products', {
      code, barcode: ean13(`20000${String(seq).padStart(7, '0')}`), nameFr, nameAr, familyId: family.id,
      baseUnitId: ctx.units.PCS.id, taxRateId: ctx.taxRates[family.tax].id, minStock,
      trackLots: tracked, trackExpiry: tracked, notes: null,
    })
    count('products')
    let packagingId = null
    if (perCarton > 1) {
      const name = familyKey === 'BOI' && perCarton === 6 ? 'Pack de 6' : `Carton de ${perCarton}`
      packagingId = (await api.post(`/masterdata/products/${product.id}/packagings`, {
        name, qtyPerPackage: perCarton, barcode: ean13(`21000${String(seq).padStart(7, '0')}`),
      })).id
      count('packagings')
    }
    // price grid: Gros +12 %, Demi-gros +18 %, Détail +30 % on the cost; the carton = units x price
    const margins = { Gros: 1.12, 'Demi-gros': 1.18, Détail: 1.3 }
    const prices = []
    for (const [levelName, margin] of Object.entries(margins)) {
      const level = ctx.levels[levelName]
      if (!level) fail(`Price level "${levelName}" not found.`)
      const unit = Math.round(cost * margin * 2) / 2
      prices.push({ priceLevelId: level.id, packagingId: null, priceHt: unit })
      if (packagingId !== null) prices.push({ priceLevelId: level.id, packagingId, priceHt: round2(unit * perCarton) })
    }
    const grid = await api.get(`/masterdata/products/${product.id}/prices`)
    await api.put(`/masterdata/products/${product.id}/prices`, { prices, version: grid.version })
    count('price grid cells', prices.length)
    ctx.products.push({
      id: product.id, code, nameFr, family: familyKey, perCarton, packagingId, cost, tracked, low, minStock,
      supplier: family.supplier,
    })
  }
  log(`${ctx.products.length} products with packagings and price grids.`)

  let phone = 0
  for (const [code, name, wilaya, commune, levelName, creditLimit, terms, kind] of CUSTOMERS) {
    phone++
    const n = String(phone).padStart(2, '0')
    const customer = await api.post('/masterdata/customers', {
      code, name, contactName: null, address: `${int(1, 120)}, rue principale`, wilaya, commune,
      phone: `0661 00 ${n} ${String(int(10, 99))}`, rc: `${wilayaCode(wilaya)}/00-99${n}${int(100, 999)} A 2${int(0, 4)}`,
      nif: `0000${wilayaCode(wilaya)}99${n}${String(int(10000, 99999))}0`.slice(0, 15),
      nis: `0000${wilayaCode(wilaya)}88${n}${String(int(10000, 99999))}0`.slice(0, 15),
      ai: `${wilayaCode(wilaya)}99${n}${int(1000, 9999)}`,
      taxRegime: code === 'C016' ? 'IFU' : 'NORMAL', tvaExempt: false, priceLevelId: ctx.levels[levelName].id,
      creditLimit, paymentTermsDays: terms, notes: null,
    })
    ctx.customers.push({
      id: customer.id, code, name, wilaya, kind, creditLimit, terms, restaurant: levelName === 'Détail',
      wholesale: levelName === 'Gros',
      weight: kind === 'bad' ? 1 : levelName === 'Gros' ? 3 : 2,
    })
    count('customers')
  }
  ctx.counter = itemsOf(await api.get('/masterdata/customers?q=COMPTOIR')).find((c) => c.code === 'COMPTOIR')

  for (const [code, name, wilaya, commune, terms] of SUPPLIERS) {
    const supplier = await api.post('/masterdata/suppliers', {
      code, name, contactName: 'Service commercial', address: "Zone d'activités", wilaya, commune,
      phone: `023 00 ${code.slice(1)} 00`, rc: `${wilayaCode(wilaya)}/00-98${code.slice(1)}${int(100, 999)} B 1${int(0, 9)}`,
      nif: `0000${wilayaCode(wilaya)}98${code.slice(1)}${int(10000, 99999)}0`.slice(0, 15),
      nis: `0000${wilayaCode(wilaya)}87${code.slice(1)}${int(10000, 99999)}0`.slice(0, 15),
      ai: `${wilayaCode(wilaya)}98${code.slice(1)}${int(1000, 9999)}`, paymentTermsDays: terms, notes: null,
    })
    ctx.suppliers[code] = { id: supplier.id, code, name, terms }
    count('suppliers')
  }
  log(`${ctx.customers.length} customers, ${SUPPLIERS.length} suppliers.`)

  // opening balances (old debts carried over from before the software) for the bad payers
  for (const c of ctx.customers.filter((x) => x.kind === 'bad')) {
    await api.post('/payments/opening-balances', {
      customerId: c.id, balanceDate: dateOf(-30), amount: int(8, 25) * 10000, notes: 'Reprise du solde (ancien logiciel)',
    })
    count('opening balances')
  }
}

function wilayaCode(wilaya) {
  return { Alger: '16', Blida: '09', Boumerdès: '35', Tipaza: '42' }[wilaya] ?? '16'
}

// ============================================================================================================
// 4. purchases: order -> receipt -> invoice -> payment
// ============================================================================================================

async function validatePurchase(id) {
  return api.post(`/purchases/documents/${id}/validate`)
}

/**
 * Orders the lines on `day`, receives them `receiveAfter` days later, invoices the receipt `invoiceAfter` days
 * later, pays it `payAfter` days after the invoice (null = left unpaid).
 */
async function purchaseCycle(day, supplierCode, lines, { receiveAfter = 2, invoiceAfter = 3, payAfter = 30, partial = false } = {}) {
  const supplier = ctx.suppliers[supplierCode]
  const depotId = ctx.centralDepot.id
  const orderBody = {
    docType: 'ORDER', supplierId: supplier.id, depotId, docDate: dateOf(day), notes: null,
    lines: lines.map((l) => ({
      productId: l.p.id, packagingId: l.p.packagingId, quantity: l.cartons,
      unitPriceHt: round2(l.p.cost * l.p.perCarton * (l.priceFactor ?? 1)),
    })),
  }
  const order = await validatePurchase((await api.post('/purchases/documents', orderBody)).id)
  count('purchase orders')

  at(day + receiveAfter, async () => {
    const receiptDay = day + receiveAfter
    const receipt = await api.post('/purchases/documents', {
      docType: 'RECEIPT', supplierId: supplier.id, depotId, docDate: dateOf(receiptDay), sourceDocumentId: order.id,
      lines: order.lines.map((ol, i) => {
        const p = lines[i].p
        const lot = p.tracked ? {
          lotNumber: `L${dateOf(receiptDay).slice(2, 10).replaceAll('-', '')}-${String(++lotSeq).padStart(3, '0')}`,
          // one lot of cream expires soon, so the "lots expiring" alert has something to show
          expiryDate: p.code === 'LAI-008' && receiptDay < 10 ? addDays(TODAY, 20) : dateOf(receiptDay + int(120, 240)),
        } : {}
        return { sourceLineId: ol.id, quantity: ol.quantity, ...lot }
      }),
    })
    const validated = await validatePurchase(receipt.id)
    for (const l of validated.lines) move(depotId, l.productId, l.qtyBase)
    count('purchase receipts')

    at(receiptDay + invoiceAfter, async () => {
      const invoiceDay = receiptDay + invoiceAfter
      const invoice = await validatePurchase((await api.post('/purchases/documents', {
        docType: 'INVOICE', supplierId: supplier.id, depotId, docDate: dateOf(invoiceDay),
        supplierInvoiceNumber: `FV-${supplierCode}-${String(int(1000, 9999))}`, supplierInvoiceDate: dateOf(invoiceDay - 1),
        paymentMethod: 'TERM', receiptIds: [receipt.id], lines: [],
      })).id)
      count('purchase invoices')
      ctx.lastPurchaseInvoice ??= {}
      ctx.lastPurchaseInvoice[supplierCode] = invoice
      if (payAfter !== null) {
        at(invoiceDay + payAfter, async () => {
          const ttc = invoice.totals.totalTtc
          const amount = partial ? Math.round(ttc * 0.5) : ttc
          const method = chance(0.6) ? 'TRANSFER' : 'CHEQUE'
          const payment = await api.post('/payments/payments', {
            direction: 'OUT', supplierId: supplier.id, paymentDate: dateOf(invoiceDay + payAfter), method, amount,
            treasuryAccountId: ctx.bankAccount.id,
            instrumentNumber: method === 'CHEQUE' ? String(4100000 + ++chequeSeq) : null,
            instrumentBank: method === 'CHEQUE' ? 'Banque Démo' : null,
            notes: partial ? 'Acompte sur facture' : null,
            allocations: [{ invoiceId: invoice.id, amount }],
          })
          await api.post(`/payments/payments/${payment.id}/validate`)
          count(`supplier payments (${method})`)
        })
      }
    })
  })
  return order
}

/** n cartons (or sacks) of every product of the supplier. */
function supplierLines(supplierCode, cartonsFor, priceFactor = 1) {
  return ctx.products.filter((p) => p.supplier === supplierCode).map((p) => ({ p, cartons: cartonsFor(p), priceFactor }))
    .filter((l) => l.cartons > 0)
}

function initialCartons(p) {
  if (p.low) return p.perCarton === 1 ? 30 : 8
  if (p.perCarton === 1) return 900
  if (p.perCarton >= 24) return 70
  return 110
}

function schedulePurchases() {
  // initial stock: one order per supplier during the first days
  SUPPLIERS.forEach(([code], i) => {
    at(i % 3, () => purchaseCycle(i % 3, code, supplierLines(code, initialCartons), {
      receiveAfter: 1 + (i % 2), invoiceAfter: 2, payAfter: ctx.suppliers[code].terms - 5, partial: code === 'F07',
    }))
  })
  // restocking: drinks, oils, dairy (new lots), at a slightly higher price (CMUP moves)
  // (its invoice falls due in the coming days and is not paid yet: the "à payer" tile shows it)
  at(58, () => purchaseCycle(58, 'F05', supplierLines('F05', () => 60, 1.03), { payAfter: null }))
  at(52, () => purchaseCycle(52, 'F01', supplierLines('F01', (p) => (p.low ? 0 : 60), 1.04), { payAfter: null }))
  at(62, () => purchaseCycle(62, 'F06', supplierLines('F06', (p) => (p.perCarton >= 24 ? 40 : 60), 1.02), { payAfter: 14 }))
  // an order the supplier could not deliver: cancelled
  at(30, async () => {
    const order = await purchaseCycleOrderOnly(30, 'F04', supplierLines('F04', () => 10))
    at(33, async () => {
      await api.post(`/purchases/documents/${order.id}/cancel`, { reason: 'Rupture chez le fournisseur' })
      count('cancelled purchase orders')
    })
  })
  // a return to the supplier (damaged goods) on the conserves invoice
  at(45, async () => {
    const invoice = ctx.lastPurchaseInvoice?.F03
    if (!invoice) return
    const lines = invoice.lines.slice(0, 2)
    const note = await api.post('/purchases/documents', {
      docType: 'CREDIT_NOTE', supplierId: ctx.suppliers.F03.id, depotId: ctx.centralDepot.id, docDate: dateOf(45),
      sourceDocumentId: invoice.id, returnsGoods: true, supplierInvoiceNumber: `AV-F03-${int(100, 999)}`,
      supplierInvoiceDate: dateOf(45), notes: 'Boîtes cabossées retournées au fournisseur',
      lines: lines.map((l) => ({ sourceLineId: l.id, quantity: 1 })),
    })
    const validated = await validatePurchase(note.id)
    for (const l of validated.lines) move(ctx.centralDepot.id, l.productId, -l.qtyBase)
    count('purchase credit notes (returns)')
  })
}

async function purchaseCycleOrderOnly(day, supplierCode, lines) {
  const order = await api.post('/purchases/documents', {
    docType: 'ORDER', supplierId: ctx.suppliers[supplierCode].id, depotId: ctx.centralDepot.id, docDate: dateOf(day),
    lines: lines.map((l) => ({
      productId: l.p.id, packagingId: l.p.packagingId, quantity: l.cartons, unitPriceHt: round2(l.p.cost * l.p.perCarton),
    })),
  })
  count('purchase orders')
  return validatePurchase(order.id)
}

// ============================================================================================================
// 5. sales
// ============================================================================================================

function pickCustomer() {
  const total = ctx.customers.reduce((s, c) => s + c.weight, 0)
  let r = random() * total
  for (const c of ctx.customers) {
    r -= c.weight
    if (r < 0) return c
  }
  return ctx.customers[0]
}

/** Lines the depot can serve (the script mirrors the stock); reserves the quantities at once. */
function saleLines(customer, depotId, { min = 2, max = 6, counter = false } = {}) {
  const lines = []
  const wanted = int(min, max)
  for (const p of shuffled(ctx.products)) {
    if (lines.length >= wanted) break
    let packagingId = null
    let quantity
    let base
    if (counter) {
      quantity = p.perCarton === 1 ? 1 : int(1, 6)
      base = quantity
    } else if (p.perCarton === 1) {
      quantity = customer.restaurant ? int(1, 3) : customer.wholesale ? int(8, 30) : int(3, 12)
      base = quantity
    } else if (customer.restaurant && chance(0.6)) {
      quantity = int(2, Math.min(24, p.perCarton * 2))
      base = quantity
    } else {
      packagingId = p.packagingId
      quantity = customer.restaurant ? 1 : customer.wholesale ? int(2, p.perCarton >= 24 ? 6 : 12)
        : int(1, p.perCarton >= 24 ? 3 : 6)
      base = quantity * p.perCarton
    }
    if (qty(depotId, p.id) < base) continue
    move(depotId, p.id, -base)
    lines.push({ productId: p.id, packagingId, quantity, discountPct: !counter && chance(0.15) ? pick([2, 3, 5]) : null })
  }
  return lines
}

async function validateSales(id) {
  return api.post(`/sales/documents/${id}/validate`, {})
}

/** Is there room under the customer's credit limit (asked to the API, as the screen does)? */
async function hasCredit(customer) {
  if (customer.creditLimit === null) return true
  const exposure = await api.get(`/sales/customers/${customer.id}/exposure`)
  return exposure.available === null || exposure.available > 150000
}

function depotFor(customer, day) {
  return customer.wilaya === 'Blida' && day > 31 && chance(0.7) ? ctx.blidaDepot.id : ctx.centralDepot.id
}

function trackInvoice(doc, customer, day) {
  const item = {
    id: doc.id, number: doc.number, customer, day, ttc: doc.totals.totalTtc, remaining: doc.totals.totalTtc,
    lines: doc.lines, paymentMethod: doc.paymentMethod, depotId: doc.depotId,
  }
  invoices.push(item)
  return item
}

/** The customer pays according to its profile: good = on time, slow = late and partly, bad = not at all. */
function schedulePayment(invoice) {
  const c = invoice.customer
  if (invoice.paymentMethod === 'CASH') {
    at(invoice.day, () => pay(invoice, invoice.day, 'CASH', invoice.remaining))
    return
  }
  if (c.kind === 'bad') return
  if (c.kind === 'good') {
    if (chance(0.85)) {
      const day = invoice.day + int(2, Math.max(3, c.terms))
      at(day, () => pay(invoice, day, payMethod(), invoice.remaining))
    }
    return
  }
  // slow
  if (chance(0.65)) {
    const day = invoice.day + c.terms + int(5, 20)
    at(day, () => pay(invoice, day, payMethod(), Math.round(invoice.remaining * pick([0.3, 0.5, 0.6]))))
  }
}

function payMethod() {
  const r = random()
  if (r < 0.3) return 'CASH'
  if (r < 0.6) return 'CHEQUE'
  if (r < 0.85) return 'TRANSFER'
  if (r < 0.93) return 'TRAITE'
  return 'CARD'
}

async function pay(invoice, day, method, amount) {
  amount = round2(Math.min(amount, invoice.remaining))
  if (amount <= 0 || invoice.cancelled) return
  const instrument = method === 'CHEQUE' || method === 'TRAITE'
  const body = {
    direction: 'IN', customerId: invoice.customer.id, paymentDate: dateOf(day), method, amount,
    treasuryAccountId: method === 'CASH' ? ctx.cashAccount.id
      : method === 'TRANSFER' ? (chance(0.8) ? ctx.bankAccount.id : ctx.ccpAccount.id)
        : method === 'CARD' ? ctx.bankAccount.id : null,
    instrumentNumber: instrument ? String((method === 'CHEQUE' ? 5200000 : 7300000) + ++chequeSeq) : null,
    instrumentBank: instrument ? pick(BANKS) : null,
    instrumentDueDate: method === 'TRAITE' ? dateOf(day + int(15, 45)) : method === 'CHEQUE' ? dateOf(day) : null,
    drawerName: instrument ? invoice.customer.name : null,
    notes: null,
    allocations: [{ invoiceId: invoice.id, amount }],
  }
  if (method === 'TRANSFER' && !ctx.cancelledPayment && day >= 20) {
    // a payment typed with a wrong amount: cancelled (it stays in the history), then typed again
    ctx.cancelledPayment = true
    const wrong = await api.post('/payments/payments', { ...body, amount: round2(amount / 10), allocations: [{ invoiceId: invoice.id, amount: round2(amount / 10) }] })
    await api.post(`/payments/payments/${wrong.id}/validate`)
    await api.post(`/payments/payments/${wrong.id}/cancel`, { reason: 'Montant saisi erroné' })
    count('cancelled customer payments')
  }
  const payment = await api.post('/payments/payments', body)
  await api.post(`/payments/payments/${payment.id}/validate`)
  invoice.remaining = round2(invoice.remaining - amount)
  count(`customer payments (${method})`)
  if (method === 'CHEQUE') cheques.push({ id: payment.id, day, customer: invoice.customer })
  return payment
}

async function directInvoice(day, customer, { paymentMethod = 'TERM', depotId } = {}) {
  depotId ??= depotFor(customer, day)
  const lines = saleLines(customer, depotId)
  if (lines.length === 0) return null
  const draft = await api.post('/sales/documents', {
    docType: 'INVOICE', customerId: customer.id, depotId, docDate: dateOf(day), paymentMethod,
    globalDiscountPct: customer.kind === 'good' && chance(0.2) ? 2 : null, lines,
  })
  const doc = await validateSales(draft.id)
  count('sales invoices (direct)')
  return trackInvoice(doc, customer, day)
}

async function delivery(day, customer, depotId) {
  depotId ??= depotFor(customer, day)
  const lines = saleLines(customer, depotId)
  if (lines.length === 0) return null
  const draft = await api.post('/sales/documents', {
    docType: 'DELIVERY', customerId: customer.id, depotId, docDate: dateOf(day), lines,
  })
  const doc = await validateSales(draft.id)
  count('delivery notes (BL)')
  const item = { id: doc.id, customer, depotId, day, lines: doc.lines }
  openDeliveries.push(item)
  return item
}

/** Proforma, then converted later to a delivery (most) or a direct invoice; a few stay open, one is cancelled. */
async function proforma(day, customer, fate) {
  const depotId = depotFor(customer, day)
  // the goods are reserved in the mirror now if the proforma will be converted (the conversion copies the lines)
  const lines = saleLines(customer, depotId)
  if (lines.length === 0) return
  if (fate === 'open' || fate === 'cancel') for (const l of lines) giveBack(depotId, l)
  const draft = await api.post('/sales/documents', {
    docType: 'PROFORMA', customerId: customer.id, depotId, docDate: dateOf(day), paymentMethod: 'TERM', lines,
    notes: 'Offre valable 15 jours',
  })
  const doc = await validateSales(draft.id)
  count('proformas')
  const later = day + int(1, 4)
  if (fate === 'cancel') {
    at(later, async () => {
      await api.post(`/sales/documents/${doc.id}/cancel`, { reason: 'Le client a renoncé' })
      count('cancelled proformas')
    })
  } else if (fate === 'delivery' || fate === 'invoice') {
    const ok = at(later, async () => {
      const converted = await api.post(`/sales/documents/${doc.id}/convert`, {
        targetType: fate === 'delivery' ? 'DELIVERY' : 'INVOICE', docDate: dateOf(later),
      })
      const validated = await validateSales(converted.id)
      if (fate === 'delivery') {
        count('delivery notes (BL)')
        openDeliveries.push({ id: validated.id, customer, depotId, day: later, lines: validated.lines })
      } else {
        count('sales invoices (from proforma)')
        schedulePayment(trackInvoice(validated, customer, later))
      }
    })
    if (!ok) for (const l of lines) giveBack(depotId, l)
  }
}

function giveBack(depotId, line) {
  const p = ctx.products.find((x) => x.id === line.productId)
  move(depotId, p.id, line.packagingId ? line.quantity * p.perCarton : line.quantity)
}

/** Weekly: the open deliveries of each customer (same depot) go on one invoice. */
async function invoiceDeliveries(day) {
  const groups = new Map()
  for (const d of openDeliveries.filter((x) => !x.invoiced && !x.cancelled && x.day <= day - 2)) {
    const key = `${d.customer.id}-${d.depotId}`
    if (!groups.has(key)) groups.set(key, [])
    groups.get(key).push(d)
  }
  for (const group of groups.values()) {
    const customer = group[0].customer
    const draft = await api.post('/sales/documents', {
      docType: 'INVOICE', customerId: customer.id, depotId: group[0].depotId, docDate: dateOf(day), paymentMethod: 'TERM',
      deliveryIds: group.map((d) => d.id), lines: [],
    })
    const doc = await validateSales(draft.id)
    for (const d of group) d.invoiced = true
    count('sales invoices (from BL)')
    schedulePayment(trackInvoice(doc, customer, day))
  }
}

function scheduleSales() {
  let cancelledDelivery = false
  let proformaCount = 0
  for (let day = 3; day < DAYS; day++) {
    if (isFriday(day)) continue
    const n = day % 7 === 3 ? 2 : chance(0.6) ? 1 : 2
    for (let i = 0; i < n; i++) {
      at(day, async () => {
        let customer = pickCustomer()
        for (let tries = 0; tries < 5 && !(await hasCredit(customer)); tries++) customer = pickCustomer()
        const r = random()
        if (r < 0.17) {
          proformaCount++
          const fate = proformaCount === 4 ? 'cancel' : day > 80 || proformaCount % 7 === 0 ? 'open'
            : proformaCount % 5 === 0 ? 'invoice' : 'delivery'
          await proforma(day, customer, fate)
        } else if (r < 0.42) {
          const bl = await delivery(day, customer)
          if (bl && !cancelledDelivery && day >= 25) {
            cancelledDelivery = true
            bl.cancelled = true
            at(day + 1, async () => {
              await api.post(`/sales/documents/${bl.id}/cancel`, { reason: 'Livraison refusée par le client' })
              for (const l of bl.lines) move(bl.depotId, l.productId, l.qtyBase)
              count('cancelled delivery notes')
            })
          }
        } else {
          const cash = chance(0.18) && customer.kind !== 'bad'
          const invoice = await directInvoice(day, customer, { paymentMethod: cash ? 'CASH' : 'TERM' })
          if (!invoice) return
          schedulePayment(invoice)
        }
      })
    }
    if (day % 7 === 6) at(day, () => invoiceDeliveries(day))
  }

  // credit notes: one with goods coming back, one commercial gesture (price only)
  at(50, async () => {
    const invoice = invoices.find((x) => !x.cancelled && x.day < 45 && x.remaining === x.ttc && x.paymentMethod === 'TERM'
      && x.lines.length >= 2 && x.lines[0].packagingId)
    if (!invoice) return
    const line = invoice.lines[0]
    const note = await api.post('/sales/documents', {
      docType: 'CREDIT_NOTE', customerId: invoice.customer.id, docDate: dateOf(50), sourceDocumentId: invoice.id,
      returnsGoods: true, notes: 'Retour marchandise : emballages endommagés',
      lines: [{ sourceLineId: line.id, quantity: 1 }],
    })
    const doc = await validateSales(note.id)
    move(invoice.depotId, line.productId, line.qtyBase / line.quantity)
    invoice.remaining = round2(invoice.remaining - doc.totals.totalTtc)
    count('sales credit notes')
  })
  at(70, async () => {
    const invoice = invoices.find((x) => !x.cancelled && x.day > 50 && x.day < 68 && x.remaining === x.ttc
      && x.paymentMethod === 'TERM')
    if (!invoice) return
    const line = invoice.lines[0]
    const note = await api.post('/sales/documents', {
      docType: 'CREDIT_NOTE', customerId: invoice.customer.id, docDate: dateOf(70), sourceDocumentId: invoice.id,
      returnsGoods: false, notes: 'Geste commercial : remise sur prix',
      lines: [{ sourceLineId: line.id, quantity: line.quantity, unitPriceHt: round2(line.unitPriceHt * 0.05) }],
    })
    const doc = await validateSales(note.id)
    invoice.remaining = round2(invoice.remaining - doc.totals.totalTtc)
    count('sales credit notes')
  })
}

// ============================================================================================================
// 6. stock: transfer, inventory count; cheques: deposit, clear, one bounced
// ============================================================================================================

function scheduleStockAndCheques() {
  at(31, async () => {
    const central = ctx.centralDepot.id
    const lines = []
    // the whole range (except the products short everywhere): 30 % of the central stock, in cartons / sacks
    for (const p of ctx.products.filter((x) => !x.low)) {
      if (p.tracked) {
        // lot-tracked: the transfer names the lot (the one with the most stock)
        const lots = await api.get(`/stock/products/${p.id}/lots?depotId=${central}`)
        const lot = lots.filter((l) => !l.expired).sort((a, b) => b.quantity - a.quantity)[0]
        const cartons = lot ? Math.floor((lot.quantity * 0.3) / p.perCarton) : 0
        if (cartons < 1) continue
        lines.push({ productId: p.id, packagingId: p.packagingId, lotId: lot.lotId, quantity: cartons })
        move(central, p.id, -cartons * p.perCarton)
        move(ctx.blidaDepot.id, p.id, cartons * p.perCarton)
        continue
      }
      const units = p.perCarton === 1 ? Math.floor(qty(central, p.id) * 0.3)
        : Math.floor((qty(central, p.id) * 0.3) / p.perCarton) * p.perCarton
      if (units < 1) continue
      lines.push({ productId: p.id, packagingId: p.perCarton === 1 ? null : p.packagingId, quantity: units / p.perCarton })
      move(central, p.id, -units)
      move(ctx.blidaDepot.id, p.id, units)
    }
    const transfer = await api.post('/stock/transfers', {
      docDate: dateOf(31), fromDepotId: central, toDepotId: ctx.blidaDepot.id,
      notes: 'Approvisionnement du dépôt de Blida', lines,
    })
    await api.post(`/stock/transfers/${transfer.id}/validate`)
    count('stock transfers')
  })

  at(75, async () => {
    const central = ctx.centralDepot.id
    const lines = []
    for (const p of ctx.products.filter((x) => !x.tracked && qty(central, x.id) > 20).slice(0, 10)) {
      const delta = pick([-3, -2, -1, 0, 0, 1])
      const counted = qty(central, p.id) + delta
      lines.push({ productId: p.id, countedQty: counted, reason: delta < 0 ? 'Casse / manquant' : delta > 0 ? 'Erreur de rangement' : null })
      move(central, p.id, delta)
    }
    const countDoc = await api.post('/stock/counts', {
      kind: 'COUNT', docDate: dateOf(75), depotId: central, notes: 'Inventaire tournant — allée A', lines,
    })
    await api.post(`/stock/counts/${countDoc.id}/validate`)
    count('inventory counts')
  })

  // every week: cheques received 3+ days ago go to the bank; the deposited ones of last week are cleared
  let bounced = false
  for (let day = 10; day < DAYS; day += 7) {
    at(day, async () => {
      const toDeposit = cheques.filter((c) => !c.deposited && c.day <= day - 3)
      if (toDeposit.length > 0) {
        await api.post('/payments/instruments/deposit', {
          paymentIds: toDeposit.map((c) => c.id), treasuryAccountId: ctx.bankAccount.id,
        })
        for (const c of toDeposit) c.deposited = day
        count('cheques deposited', toDeposit.length)
      }
      for (const c of cheques.filter((x) => x.deposited && !x.done && x.deposited <= day - 7)) {
        c.done = true
        if (!bounced && c.customer.kind === 'slow') {
          bounced = true
          await api.post(`/payments/payments/${c.id}/bounce`, { reason: 'Chèque impayé : provision insuffisante' })
          count('cheques bounced')
        } else {
          await api.post(`/payments/payments/${c.id}/clear`, {})
          count('cheques cleared')
        }
      }
    })
  }
}

// ============================================================================================================
// 7. today: counter sales in two cash sessions (one closed with a small difference, one still open), drafts
// ============================================================================================================

async function counterSales(sessionCount) {
  const central = ctx.centralDepot.id
  for (let i = 0; i < sessionCount; i++) {
    const lines = saleLines({ restaurant: true }, central, { min: 1, max: 4, counter: true })
    if (lines.length === 0) continue
    const r = random()
    const method = r < 0.8 ? 'CASH' : r < 0.9 ? 'CARD' : 'CHEQUE'
    const named = method === 'CHEQUE' || chance(0.15)
    const customer = named ? ctx.customers.find((c) => c.code === 'C016') : null
    await api.post('/sales/counter', {
      customerId: customer?.id ?? null, depotId: central, paymentMethod: method, lines,
      treasuryAccountId: method === 'CARD' ? ctx.bankAccount.id : null,
      instrumentNumber: method === 'CHEQUE' ? String(5300000 + ++chequeSeq) : null,
      instrumentBank: method === 'CHEQUE' ? pick(BANKS) : null,
      instrumentDueDate: method === 'CHEQUE' ? TODAY : null,
      drawerName: method === 'CHEQUE' ? customer.name : null,
    })
    count(`counter sales (${method})`)
  }
}

async function today() {
  // session 1 has been open since the start (cash payments went into it): a few counter sales, then closed
  await counterSales(12)
  const cash = await api.get(`/treasury/accounts/${ctx.cashAccount.id}`)
  const counted = round2(cash.balance - 150)
  await api.post(`/treasury/cash-sessions/${ctx.session.id}/close`, {
    countedAmount: counted, notes: 'Écart constaté au comptage (pièces manquantes)',
  })
  count('cash sessions closed')
  // session 2: still open, as at the shop right now
  await api.post('/treasury/cash-sessions', { accountId: ctx.cashAccount.id, openingAmount: counted, notes: 'Après-midi' })
  count('cash sessions open')
  await counterSales(8)

  // a few drafts, as in a real day (they can be finished or deleted from the screens)
  for (const customer of [ctx.customers[1], ctx.customers[16]]) {
    const lines = saleLines(customer, ctx.centralDepot.id, { min: 2, max: 3 })
    for (const l of lines) giveBack(ctx.centralDepot.id, l) // a draft does not move stock
    await api.post('/sales/documents', {
      docType: 'INVOICE', customerId: customer.id, depotId: ctx.centralDepot.id, docDate: TODAY, paymentMethod: 'TERM', lines,
    })
    count('draft sales invoices')
  }
  const lowLines = ctx.products.filter((p) => p.low).map((p) => ({
    productId: p.id, packagingId: p.packagingId, quantity: p.perCarton === 1 ? 50 : 20,
    unitPriceHt: round2(p.cost * p.perCarton),
  }))
  for (const supplierCode of [...new Set(ctx.products.filter((p) => p.low).map((p) => p.supplier))].slice(0, 1)) {
    await api.post('/purchases/documents', {
      docType: 'ORDER', supplierId: ctx.suppliers[supplierCode].id, depotId: ctx.centralDepot.id, docDate: TODAY,
      notes: 'Réassort des produits sous le seuil', lines: lowLines.filter((l) => ctx.products.find((p) => p.id === l.productId).supplier === supplierCode),
    })
    count('draft purchase orders')
  }
}

// ============================================================================================================
// main
// ============================================================================================================

function fail(message) {
  console.error(`\nREFUSED: ${message}`)
  process.exit(1)
}

const started = Date.now()

async function main() {
  console.log(`Demo data -> ${BASE_URL} (today = ${TODAY}, documents from ${dateOf(0)})`)
  const me = await login()
  await guardFreshTenant()
  await settings(me)
  await masterData()

  // the cash box is opened first: the cash payments of the period and the counter sales go through it
  ctx.session = await api.post('/treasury/cash-sessions', {
    accountId: ctx.cashAccount.id, openingAmount: 20000, notes: 'Fonds de caisse',
  })

  schedulePurchases()
  scheduleSales()
  scheduleStockAndCheques()
  for (let day = 0; day <= DAYS; day++) {
    const tasks = agenda.get(day) ?? []
    // tasks may add tasks for the same day: run until the list is empty
    for (let i = 0; i < tasks.length; i++) await tasks[i]()
    if (day % 15 === 0) log(`day ${day}/${DAYS} (${dateOf(day)}) done — ${requestCount} API calls so far`)
  }
  await today()

  const seconds = ((Date.now() - started) / 1000).toFixed(1)
  console.log(`\nDone in ${seconds} s, ${requestCount} API calls. Created:`)
  for (const [kind, n] of Object.entries(counts).sort(([a], [b]) => a.localeCompare(b))) console.log(`  ${String(n).padStart(5)}  ${kind}`)
  const salesDocs = Object.entries(counts).filter(([k]) => /^(sales|delivery|proformas|counter|draft sales)/.test(k))
    .reduce((s, [, n]) => s + n, 0)
  const purchaseDocs = Object.entries(counts).filter(([k]) => /^(purchase|draft purchase)/.test(k) && !/cancelled/.test(k))
    .reduce((s, [, n]) => s + n, 0)
  console.log(`  -> ${salesDocs} sales documents, ${purchaseDocs} purchase documents.`)
  console.log('\nDemo users (temporary passwords, to change at first login):')
  for (const u of USERS) console.log(`  ${u.fullName} — login ${u.phone} — ${u.temporaryPassword}`)
}

main().catch((error) => {
  if (error instanceof ApiError) {
    console.error(`\nAPI ERROR ${error.status} ${error.code}: ${error.message}`)
    if (error.call) console.error(`  on ${error.call}`)
    if (Object.keys(error.details ?? {}).length > 0) console.error(`  details: ${JSON.stringify(error.details)}`)
    if (error.body !== undefined) console.error(`  request body: ${JSON.stringify(error.body).slice(0, 1500)}`)
  } else {
    console.error(error)
  }
  process.exit(1)
})
