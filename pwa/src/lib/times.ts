/**
 * Game durations from HowLongToBeat, prebuilt per console by `npm run build-times` into
 * public/db/time-<console>.json, so the ficha can show them without API calls.
 */
import type { ConsoleId } from './consoles.js'
import { fetchData } from './data.js'
import { looseKey } from './names.js'

export interface TimesDb {
  generated: string
  source: string
  /** looseKey → [historia (main story), con extras, al 100 %] in hours, null when missing */
  games: Record<string, [number | null, number | null, number | null]>
}

export interface Durations {
  historia: number | null
  extras: number | null
  completo: number | null
  source: string
}

export function makeLookup(db: TimesDb): (name: string) => Durations | null {
  return (name) => {
    const t = db.games[looseKey(name)]
    // Not just «is there something»: a game called «Constructor» finds the object's own constructor
    if (!Array.isArray(t)) return null
    const [historia, extras, completo] = t
    if (historia == null && extras == null && completo == null) return null
    return { historia, extras, completo, source: db.source }
  }
}

/** The Historia time as the covers show it, whole hours like on the stick: «8 h», «<1 h». */
export function coverHours(h: number): string {
  return h < 1 ? '<1 h' : `${Math.round(h)} h`
}

const cache = new Map<ConsoleId, Promise<TimesDb>>()

/** Loads (once) the prebuilt times of a console. */
export function loadTimesDb(id: ConsoleId): Promise<TimesDb> {
  let p = cache.get(id)
  if (!p) {
    p = fetchData<TimesDb>(`db/time-${id}.json`)
    p.catch(() => cache.delete(id))
    cache.set(id, p)
  }
  return p
}

/**
 * Lookup for a console's games. Game Boy Color sets often include original Game Boy games (Pokémon
 * Red/Blue/Yellow…), so for GBC the Game Boy data fills in what the GBC data lacks.
 */
export async function loadTimes(id: ConsoleId): Promise<(name: string) => Durations | null> {
  const own = makeLookup(await loadTimesDb(id))
  const gb = id === 'gbc' ? makeLookup(await loadTimesDb('gb')) : null
  return (name) => own(name) ?? (gb ? gb(name) : null)
}
