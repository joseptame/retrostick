/**
 * Builds public/db/time-<console>.json: how long each store game takes (HowLongToBeat's «Main Story»,
 * «Main + Extras» and «Completionist»), as the loose keys the app matches titles with (looseKey), so
 * RetroShop's «⏱ Duración» filter, its ficha, Detalles and the webapp's ficha can show them.
 *
 *   npx tsx scripts/build-times.ts [console…]
 *
 * The times come from a full HowLongToBeat dump (a community scrape, ~166k entries) kept in
 * scripts/.hltb/hltb_filtered.csv (gitignored). If it isn't there it is downloaded from GitHub once.
 *
 * Output per console: { generated, source: "HowLongToBeat", games: { [looseKey]: [historia, extras, completo] } }
 * in hours with one decimal; null when a time is missing; a game with no time at all is left out.
 */
import { existsSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { looseKey, bestVariants, displayTitle } from '../src/lib/names.ts'
import { ES_TITLES } from '../src/lib/psx-es.ts'

const CACHE = 'scripts/.hltb/hltb_filtered.csv'
const CSV_URL = 'https://raw.githubusercontent.com/johagan94/hltb-dataset-plugin/main/dataset/hltb_dataset_filtered.csv'

const CONSOLES: Record<string, string[]> = {
  nes: ['NES'],
  snes: ['Super Nintendo'],
  gb: ['Game Boy'],
  gbc: ['Game Boy Color'],
  gba: ['Game Boy Advance'],
  md: ['Sega Mega Drive/Genesis'],
  sms: ['Sega Master System'],
  n64: ['Nintendo 64'],
  neogeo: ['Neo Geo', 'Neo Geo CD'],
  psx: ['PlayStation'],
}

/**
 * Titles that HLTB knows under another name than No-Intro's. Mostly the American renumbering of Final Fantasy
 * (SNES «Final Fantasy II»/«III» are IV/VI) and Pokémon Red/Blue, which HLTB keeps as one game.
 */
const EQUIV: Record<string, Record<string, string>> = {
  snes: {
    finalfantasyii: 'finalfantasyiv', finalfantasyiii: 'finalfantasyvi', choplifteriiirescuesurvive: 'choplifteriii',
    simcity2000theultimatecitysimulator: 'simcity2000', flashbackthequestforidentity: 'flashback',
  },
  psx: {
    ctrcrashteamracing: 'crashteamracing', driveryouarethewheelman: 'driver', warhawktheredmercurymissions: 'warhawk',
    gekidourbanfighters: 'gekido', jetmoto2championshipedition: 'jetmoto2',
  },
  gb: {
    pokemonredversion: 'pokemonredandblue', pokemonblueversion: 'pokemonredandblue',
    pokemonred: 'pokemonredandblue', pokemonblue: 'pokemonredandblue',
  },
}

/**
 * The same title written two ways: roman or arabic numbers («Streets of Rage II» / «2»), «&» / «and», and the
 * brand one of the two puts in front («Disney's Aladdin», «Sid Meier's Civilization II»).
 */
const ROMAN: Record<string, string> = { ii: '2', iii: '3', iv: '4', v: '5', vi: '6', vii: '7', viii: '8', ix: '9', x: '10' }
const normal = (name: string): string =>
  displayTitle(name).normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/\b(walt disney's|disney's|disney-pixar|disney presents|disney|tom clancy's|marvel's|sid meier's|dreamworks)\b/g, ' ')
    .replace(/\bthe\b|\bversus\b/g, (w) => (w === 'versus' ? 'vs' : ' '))
    .split(/[^a-z0-9]+/).map((w) => ROMAN[w] ?? w).join('')

/** Shortest key allowed for a partial (suffix/prefix) match, so short names don't match by accident. */
const MIN_PARTIAL = 10

if (!existsSync(CACHE)) {
  console.log('Bajando el volcado HowLongToBeat…')
  mkdirSync('scripts/.hltb', { recursive: true })
  const res = await fetch(CSV_URL)
  if (!res.ok) throw new Error(`Descarga fallida (${res.status})`)
  writeFileSync(CACHE, Buffer.from(await res.arrayBuffer()))
}

// ---- CSV (UTF-8, quoted fields) ----
function parseCsv(text: string): string[][] {
  const rows: string[][] = []
  let row: string[] = []
  let cur = ''
  let inQ = false
  for (let i = 0; i < text.length; i++) {
    const c = text[i]
    if (inQ) { if (c === '"') { if (text[i + 1] === '"') { cur += '"'; i++ } else inQ = false } else cur += c }
    else if (c === '"') inQ = true
    else if (c === ',') { row.push(cur); cur = '' }
    else if (c === '\n') { row.push(cur); rows.push(row); row = []; cur = '' }
    else if (c !== '\r') cur += c
  }
  if (cur !== '' || row.length) { row.push(cur); rows.push(row) }
  return rows
}

interface Times { main: number | null; plus: number | null; comp: number | null }

/** Hours with one decimal (the CSV already holds hours). */
const one = (s: string): number | null => {
  const n = Number(s)
  return Number.isFinite(n) && n > 0 ? Math.round(n * 10) / 10 : null
}

const rows = parseCsv(readFileSync(CACHE, 'utf8'))
const header = rows[0]
const idx = (n: string) => header.indexOf(n)

// One index per console: its platforms' games, by loose key.
const byConsole = new Map<string, Map<string, Times>>()
const byNormal = new Map<string, Map<string, Times>>()
for (const c of Object.keys(CONSOLES)) { byConsole.set(c, new Map()); byNormal.set(c, new Map()) }
for (let r = 1; r < rows.length; r++) {
  const row = rows[r]
  if (row[idx('type')] !== 'game') continue
  const name = row[idx('name')]
  const plats = (row[idx('platform')] ?? '').split(',').map((s) => s.trim())
  const times: Times = { main: one(row[idx('main_story')]), plus: one(row[idx('main_plus_sides')]), comp: one(row[idx('completionist')]) }
  if (times.main == null && times.plus == null && times.comp == null) continue
  const key = looseKey(name)
  if (!key) continue
  for (const [c, ps] of Object.entries(CONSOLES)) {
    if (!ps.some((p) => plats.includes(p))) continue
    if (!byConsole.get(c)!.has(key)) byConsole.get(c)!.set(key, times)
    if (!byNormal.get(c)!.has(normal(name))) byNormal.get(c)!.set(normal(name), times)
  }
}

const only = process.argv.slice(2)

function makeLookup(c: string): (name: string) => Times | null {
  const idx = byConsole.get(c)!
  const keys = idx.keys()
  return (name) => {
    const key = looseKey(name)
    if (!key) return null
    const hit = (k: string) => idx.get(k) ?? null
    // Known renames first, then the exact key, then without a trailing "version"/"edicion".
    const eq = EQUIV[c]?.[key]
    if (eq && idx.has(eq)) return hit(eq)
    if (idx.has(key)) return hit(key)
    for (const v of [key.replace(/version$/, ''), key.replace(/edicion(es)?$/, '')]) {
      if (v !== key && idx.has(v)) return hit(v)
    }
    // A «starring» tail HLTB leaves out: «Tomb Raider II - Starring Lara Croft» is its «Tomb Raider II».
    const plain = looseKey(name.replace(/\s*-?\s+(starring|featuring)\s[^(]*/i, ' '))
    if (plain && plain !== key && idx.has(plain)) return hit(plain)
    const same = byNormal.get(c)!.get(normal(name))
    if (same) return same
    // Otherwise a key that ends with the other ("007 - Everything or Nothing" ↔ "James Bond 007: Everything or Nothing").
    if (key.length >= MIN_PARTIAL) {
      let best: string | null = null
      for (const k of keys) {
        if (k.length < MIN_PARTIAL) continue
        if ((k.endsWith(key) || key.endsWith(k)) && (best === null || Math.min(k.length, key.length) > Math.min(best.length, key.length))) best = k
      }
      if (best) return hit(best)
    }
    return null
  }
}

function build(c: string) {
  const lookup = makeLookup(c)
  const db = JSON.parse(readFileSync(`public/db/${c}.json`, 'utf8'))
  const entries = bestVariants((db.names as string[]).map((name) => ({ name })))
  const games: Record<string, (number | null)[]> = {}
  const add = (name: string, t: Times) => {
    const key = looseKey(name)
    if (!key || games[key]) return
    if (t.main == null && t.plus == null && t.comp == null) return
    games[key] = [t.main, t.plus, t.comp]
  }
  for (const e of entries) {
    const t = lookup(e.name)
    if (t) add(e.name, t)
  }
  // PlayStation in Spanish: looked up by their European title, kept under both their Spanish and European keys
  // (the stick sees the Spanish title, the webapp the European one).
  if (c === 'psx') {
    const es = JSON.parse(readFileSync('public/db/psx-es.json', 'utf8'))
    for (const g of (es.es as { t: string }[])) {
      const euro = ES_TITLES[g.t] ?? g.t
      const t = lookup(euro)
      if (!t) continue
      add(g.t, t)
      add(euro, t)
    }
  }
  writeFileSync(`public/db/time-${c}.json`, JSON.stringify({ generated: new Date().toISOString(), source: 'HowLongToBeat', games }))
  console.log(`${c}: ${Object.keys(games).length} juegos con tiempo`)
}

for (const c of Object.keys(CONSOLES)) {
  if (only.length && !only.includes(c)) continue
  build(c)
}
