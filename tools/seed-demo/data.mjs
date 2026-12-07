// Demo catalogue for tools/seed-demo/seed.mjs. ALL names, numbers and identifiers are INVENTED: no real brand,
// company, person, NIF/NIS/RC/AI or bank account. Barcodes use the GS1 "200-299" range (restricted circulation,
// never assigned to a real product).

export const COMPANY = {
  tradeName: 'Démo Grossiste — Alimentation générale',
  legalForm: 'SARL',
  address: "Zone d'activités, lot n° 27",
  wilaya: 'Alger',
  commune: 'Oued Smar',
  phone: '023 00 00 00',
  email: 'contact@demo-grossiste.example',
  rc: '16/00-9900123 B 19',
  nif: '000016990012345',
  nis: '000016990054321',
  ai: '16990012345',
  rib: '00799999000000123456',
  bankName: 'Banque Démo — agence Oued Smar',
  capitalSocial: 10000000,
  maxDiscountPct: 10,
}

// Illustrative brackets for the demo only: the real ones come from the current Loi de Finances (BLUEPRINT).
export const STAMP_DUTY = [
  { validFrom: '2026-01-01', amountFrom: 0, amountTo: 30000, ratePct: 1, minAmount: 5 },
  { validFrom: '2026-01-01', amountFrom: 30000, amountTo: 100000, ratePct: 1.5, minAmount: 0 },
  { validFrom: '2026-01-01', amountFrom: 100000, amountTo: null, ratePct: 2, minAmount: 0 },
]

export const CENTRAL_DEPOT = {
  name: 'Dépôt central Birtouta',
  address: 'Route nationale, zone de stockage n° 4',
  wilaya: 'Alger',
  phone: '023 00 00 01',
}
export const BLIDA_DEPOT = {
  code: 'BLI',
  name: 'Dépôt Blida',
  address: 'Zone industrielle, hangar n° 9',
  wilaya: 'Blida',
  phone: '025 00 00 02',
}

// Logins are unique across ALL tenants: the phone is 0770 + the tenant id (4 digits) + this suffix.
export const USERS = [
  { fullName: 'Karim Vendeur (démo)', phoneSuffix: '01', role: 'Commercial', depot: null },
  { fullName: 'Nadia Magasinière (démo)', phoneSuffix: '02', role: 'Magasinier', depot: 'BLI' },
]

// family name, TVA code, supplier code
export const FAMILIES = [
  { key: 'HUI', name: 'Huiles', tax: 'TVA9', supplier: 'F01' },
  { key: 'SEM', name: 'Semoule & farines', tax: 'EXO', supplier: 'F02' },
  { key: 'CON', name: 'Conserves', tax: 'TVA19', supplier: 'F03' },
  { key: 'CAF', name: 'Café & thé', tax: 'TVA19', supplier: 'F04' },
  { key: 'BOI', name: 'Boissons', tax: 'TVA19', supplier: 'F05' },
  { key: 'LAI', name: 'Produits laitiers longue conservation', tax: 'TVA9', supplier: 'F06' },
  { key: 'DET', name: 'Détergents', tax: 'TVA19', supplier: 'F07' },
  { key: 'HYG', name: 'Hygiène', tax: 'TVA19', supplier: 'F08' },
]

// [family, nameFr, nameAr, unitsPerCarton (1 = sold by the unit / sack, no packaging), unit cost HT, flags]
// flags: L = lot + expiry tracked, low = never restocked and high minimum (shows in the low-stock alert)
export const PRODUCTS = [
  ['HUI', 'Huile de table 1 L', 'زيت المائدة 1 لتر', 12, 170],
  ['HUI', 'Huile de table 2 L', 'زيت المائدة 2 لتر', 6, 330],
  ['HUI', 'Huile de table 5 L', 'زيت المائدة 5 لتر', 4, 790],
  ['HUI', 'Huile de tournesol 1 L', 'زيت عباد الشمس 1 لتر', 12, 250],
  ['HUI', "Huile d'olive vierge 1 L", 'زيت الزيتون البكر 1 لتر', 12, 1100, 'low'],
  ['HUI', "Huile d'olive vierge 5 L", 'زيت الزيتون البكر 5 لتر', 4, 5200],
  ['HUI', 'Margarine de table 500 g', 'سمن نباتي 500 غ', 24, 140],

  ['SEM', 'Semoule extra fine 25 kg', 'سميد رفيع جدا 25 كغ', 1, 1100],
  ['SEM', 'Semoule moyenne 25 kg', 'سميد متوسط 25 كغ', 1, 1050],
  ['SEM', 'Semoule grosse 10 kg', 'سميد خشن 10 كغ', 1, 450],
  ['SEM', 'Farine boulangère 50 kg', 'فرينة الخبز 50 كغ', 1, 2000],
  ['SEM', 'Farine pâtissière 1 kg', 'فرينة الحلويات 1 كغ', 10, 85],
  ['SEM', 'Couscous moyen 1 kg', 'كسكس متوسط 1 كغ', 12, 130],
  ['SEM', 'Pâtes spaghetti 500 g', 'معكرونة سباغيتي 500 غ', 24, 60],
  ['SEM', 'Vermicelle 500 g', 'شعيرية 500 غ', 24, 62, 'low'],

  ['CON', 'Double concentré de tomate 400 g', 'طماطم مركزة مضاعفة 400 غ', 24, 110],
  ['CON', 'Concentré de tomate 800 g', 'طماطم مركزة 800 غ', 12, 200],
  ['CON', "Thon à l'huile 160 g", 'تونة بالزيت 160 غ', 48, 210],
  ['CON', "Sardines à l'huile 125 g", 'سردين بالزيت 125 غ', 50, 95],
  ['CON', 'Harissa 135 g', 'هريسة 135 غ', 24, 70],
  ['CON', 'Petits pois 400 g', 'جلبانة 400 غ', 24, 120],
  ['CON', 'Pois chiches 400 g', 'حمص 400 غ', 24, 115],
  ['CON', "Confiture d'abricot 370 g", 'مربى المشمش 370 غ', 12, 180],

  ['CAF', 'Café moulu 250 g', 'قهوة مطحونة 250 غ', 20, 280],
  ['CAF', 'Café moulu 500 g', 'قهوة مطحونة 500 غ', 12, 540],
  ['CAF', 'Café en grains 1 kg', 'قهوة حبوب 1 كغ', 10, 1050],
  ['CAF', 'Thé vert 250 g', 'شاي أخضر 250 غ', 20, 230],
  ['CAF', 'Thé noir 25 sachets', 'شاي أسود 25 كيس', 24, 150],
  ['CAF', 'Chicorée 250 g', 'هندباء 250 غ', 20, 160, 'low'],
  ['CAF', 'Infusion verveine 20 sachets', 'منقوع اللويزة 20 كيس', 24, 120],

  ['BOI', 'Eau minérale 1,5 L', 'مياه معدنية 1.5 لتر', 6, 30],
  ['BOI', 'Eau minérale 0,5 L', 'مياه معدنية 0.5 لتر', 12, 18],
  ['BOI', 'Eau gazeuse 1 L', 'مياه غازية 1 لتر', 6, 45],
  ['BOI', 'Boisson gazeuse cola 1 L', 'مشروب غازي كولا 1 لتر', 6, 70],
  ['BOI', 'Boisson gazeuse orange 2 L', 'مشروب غازي برتقال 2 لتر', 6, 110],
  ['BOI', "Jus d'orange 1 L", 'عصير البرتقال 1 لتر', 6, 140],
  ['BOI', 'Nectar abricot 1 L', 'عصير المشمش 1 لتر', 6, 135],
  ['BOI', 'Boisson fruitée 25 cl', 'مشروب بالفواكه 25 سل', 24, 35],

  ['LAI', 'Lait UHT entier 1 L', 'حليب كامل الدسم معقم 1 لتر', 12, 105, 'L'],
  ['LAI', 'Lait UHT demi-écrémé 1 L', 'حليب نصف دسم معقم 1 لتر', 12, 100, 'L'],
  ['LAI', 'Lait en poudre 500 g', 'حليب بودرة 500 غ', 24, 520, 'L'],
  ['LAI', 'Lait en poudre 2,5 kg', 'حليب بودرة 2.5 كغ', 6, 2400],
  ['LAI', 'Fromage fondu 8 portions', 'جبن مطبوخ 8 قطع', 48, 150, 'L'],
  ['LAI', 'Fromage fondu 16 portions', 'جبن مطبوخ 16 قطعة', 24, 280, 'L'],
  ['LAI', 'Lait concentré sucré 397 g', 'حليب مركز محلى 397 غ', 48, 190],
  ['LAI', 'Crème UHT 20 cl', 'قشدة معقمة 20 سل', 24, 95, 'L'],

  ['DET', 'Lessive poudre 1 kg', 'مسحوق الغسيل 1 كغ', 12, 260],
  ['DET', 'Lessive poudre 4 kg', 'مسحوق الغسيل 4 كغ', 4, 950],
  ['DET', 'Lessive liquide 3 L', 'سائل الغسيل 3 لتر', 4, 780],
  ['DET', 'Liquide vaisselle 1 L', 'سائل غسل الأواني 1 لتر', 12, 150],
  ['DET', 'Eau de javel 1 L', 'ماء جافيل 1 لتر', 12, 55],
  ['DET', 'Eau de javel 5 L', 'ماء جافيل 5 لتر', 4, 230],
  ['DET', 'Nettoyant sol 1 L', 'منظف الأرضيات 1 لتر', 12, 170],
  ['DET', 'Savon de ménage 400 g', 'صابون منزلي 400 غ', 36, 70, 'low'],

  ['HYG', 'Savon de toilette 125 g', 'صابون الحمام 125 غ', 72, 55],
  ['HYG', 'Shampooing 400 ml', 'شامبو 400 مل', 12, 230],
  ['HYG', 'Gel douche 500 ml', 'جل الاستحمام 500 مل', 12, 250],
  ['HYG', 'Dentifrice 75 ml', 'معجون الأسنان 75 مل', 48, 120],
  ['HYG', 'Papier hygiénique x6', 'ورق صحي 6 لفات', 8, 210],
  ['HYG', 'Mouchoirs boîte x100', 'مناديل علبة 100', 24, 90],
  ['HYG', 'Couches bébé taille 4 x30', 'حفاظات أطفال مقاس 4 ×30', 6, 1300, 'low'],
  ['HYG', 'Serviettes hygiéniques x10', 'فوط صحية 10', 24, 140],
]

// code, name, wilaya, commune, price level, credit limit (null = none), payment terms (days), kind
// kind: good = pays on time, slow = pays late / partly, bad = never pays (overdue balance)
export const CUSTOMERS = [
  ['C001', 'Superette El Amel', 'Alger', 'Bab Ezzouar', 'Demi-gros', 600000, 30, 'good'],
  ['C002', 'Épicerie Ennour', 'Alger', 'Kouba', 'Gros', null, 30, 'good'],
  ['C003', 'Superette Les Oliviers', 'Alger', 'Dely Ibrahim', 'Demi-gros', 800000, 30, 'slow'],
  ['C004', 'Alimentation Générale Ibn Sina', 'Alger', 'Hussein Dey', 'Gros', null, 15, 'good'],
  ['C005', 'Restaurant Le Jardin', 'Alger', 'Alger Centre', 'Détail', 250000, 15, 'good'],
  ['C006', 'Épicerie du Marché', 'Alger', 'El Harrach', 'Gros', null, 30, 'bad'],
  ['C007', 'Superette Ciel Bleu', 'Alger', 'Chéraga', 'Demi-gros', 500000, 30, 'good'],
  ['C008', 'Pizzeria La Marina', 'Alger', 'Bordj El Kiffan', 'Détail', 150000, 15, 'slow'],
  ['C009', 'Mini-market Errahma', 'Alger', 'Baraki', 'Gros', null, 30, 'good'],
  ['C010', 'Épicerie El Baraka', 'Blida', 'Blida', 'Gros', null, 30, 'good'],
  ['C011', 'Superette Les Roses', 'Blida', 'Boufarik', 'Demi-gros', 700000, 30, 'good'],
  ['C012', 'Restaurant Chez Mourad', 'Blida', 'Ouled Yaïch', 'Détail', 200000, 15, 'bad'],
  ['C013', 'Alimentation Générale El Fath', 'Blida', 'Larbaâ', 'Gros', null, 30, 'slow'],
  ['C014', 'Épicerie Essalam', 'Blida', 'Beni Mered', 'Gros', null, 30, 'good'],
  ['C015', 'Superette La Mitidja', 'Blida', 'Mouzaïa', 'Demi-gros', 500000, 30, 'good'],
  ['C016', 'Fast-food Le Coin Chaud', 'Blida', 'Blida', 'Détail', null, 0, 'good'],
  ['C017', 'Superette Ennakhla', 'Boumerdès', 'Boumerdès', 'Demi-gros', 600000, 30, 'good'],
  ['C018', 'Épicerie Les Dunes', 'Boumerdès', 'Corso', 'Gros', null, 30, 'slow'],
  ['C019', 'Restaurant Le Phare', 'Boumerdès', 'Zemmouri', 'Détail', 200000, 15, 'good'],
  ['C020', 'Alimentation Générale Tidjani', 'Boumerdès', 'Thénia', 'Gros', null, 30, 'bad'],
  ['C021', 'Mini-market El Wafa', 'Boumerdès', 'Boudouaou', 'Demi-gros', null, 30, 'good'],
  ['C022', 'Superette Port-Plage', 'Tipaza', 'Tipaza', 'Demi-gros', 500000, 30, 'good'],
  ['C023', 'Restaurant La Corniche', 'Tipaza', 'Cherchell', 'Détail', 200000, 15, 'slow'],
  ['C024', 'Épicerie Ennasr', 'Tipaza', 'Koléa', 'Gros', null, 30, 'good'],
  ['C025', 'Alimentation Générale Errayane', 'Tipaza', 'Hadjout', 'Gros', null, 30, 'good'],
]

export const SUPPLIERS = [
  ['F01', 'Huilerie Nour Mitidja SARL', 'Blida', 'Boufarik', 45],
  ['F02', 'Moulins Démo du Sahel SPA', 'Alger', 'Baba Ali', 30],
  ['F03', 'Conserverie Atlas Démo', 'Blida', 'Larbaâ', 30],
  ['F04', 'Torréfaction Démo El Bahdja', 'Alger', 'Rouiba', 30],
  ['F05', 'Eaux & Boissons Démo du Littoral', 'Boumerdès', 'Khemis El Khechna', 30],
  ['F06', 'Laiterie Démo des Hauts Plateaux', 'Blida', 'Beni Tamou', 15],
  ['F07', 'Détergents Démo Chélif', 'Alger', 'Réghaïa', 45],
  ['F08', 'Hygiène Plus Distribution Démo', 'Tipaza', 'Fouka', 30],
]

export const BANKS = ['Banque Démo A', 'Banque Démo B', 'Banque Démo C', 'CCP Démo']
