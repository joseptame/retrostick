/**
 * Where libretro-thumbnails' pictures come from (README 7.5). Their server goes first while it answers; when it
 * doesn't (it ran out of space in late November 2026, libretro-thumbnails#174) the same files come from their
 * repository on GitHub, through the wsrv.nl CDN or githack. The app does the same (android Covers.kt).
 */
const PROXY = 'https://wsrv.nl/?url='
const LIBRETRO = /^https:\/\/thumbnails\.libretro\.com\/([^/]+)\/(Named_[A-Za-z]+)\/([^/?]+)$/
const REPO = /^https:\/\/raw\.githubusercontent\.com\/libretro-thumbnails\/[^/]+\/master\/Named_[A-Za-z]+\/[^/?]+$/
const PROBE = 'https://thumbnails.libretro.com/Nintendo%20-%20Super%20Nintendo%20Entertainment%20System/Named_Boxarts/Super%20Mario%20World%20%28Europe%29.png'

let libretroUp = false

/** Asks for one cover that is always there. A new address each hour: the service worker keeps what loads. */
export function probeLibretro() {
  const img = new Image()
  img.onload = () => { libretroUp = true }
  img.onerror = () => { libretroUp = false }
  img.src = `${PROBE}?h=${Math.floor(Date.now() / 3_600_000)}`
}

/** The file in the repository behind a picture's URL (resized or not), or null when it isn't one of libretro's. */
export function repoFile(url: string): string | null {
  const original = url.startsWith(PROXY) ? (new URL(url).searchParams.get('url') ?? '') : url
  if (REPO.test(original)) return original
  const m = LIBRETRO.exec(original)
  if (!m) return null
  const system = decodeURIComponent(m[1]).replace(/ /g, '_')
  return `https://raw.githubusercontent.com/libretro-thumbnails/${system}/master/${m[2]}/${m[3]}`
}

/** The addresses to try for a picture, in order. Anything that isn't libretro's (IGDB, YouTube) is just itself. */
export function thumbSources(url: string, up: boolean = libretroUp): string[] {
  const repo = repoFile(url)
  if (!repo) return [url]
  const proxied = url.startsWith(PROXY)
  const original = proxied ? new URL(url).searchParams.get('url')! : url
  const size = proxied ? url.slice(url.indexOf('&w=')) : '&w=400&output=webp&q=80'
  const github = [`${PROXY}${encodeURIComponent(repo)}${size}`, repo.replace('raw.githubusercontent.com', 'rawcdn.githack.com')]
  if (!LIBRETRO.test(original)) return github
  const theirs = [`${PROXY}${encodeURIComponent(original)}${size}`, original]
  return up ? [...theirs, ...github] : [...github, ...theirs]
}

/** In the repository a symlink is a small text with the name of the file it points to: that file's URL, or null. */
export async function linkedThumb(url: string): Promise<string | null> {
  const repo = repoFile(url)
  if (!repo) return null
  const res = await fetch(repo)
  if (!res.ok || !res.headers.get('content-type')?.startsWith('text/')) return null
  const name = (await res.text()).trim()
  if (!name.endsWith('.png') || name.includes('/')) return null
  return repo.slice(0, repo.lastIndexOf('/') + 1) + encodeURIComponent(name)
}
