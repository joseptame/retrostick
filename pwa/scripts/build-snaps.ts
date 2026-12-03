/**
 * public/db/snaps-<console>.json: the names of the title screens and in-game captures in libretro-thumbnails'
 * repositories, for api/igdb.ts when their server can't list them. Symlinks are left out (the CDNs bring them
 * as text). Uses GitHub's API without a key: 3 requests per console, of the 60 an hour it allows.
 */
import { writeFileSync } from 'node:fs'

const REPOS: Record<string, string> = {
  nes: 'Nintendo_-_Nintendo_Entertainment_System', snes: 'Nintendo_-_Super_Nintendo_Entertainment_System',
  gb: 'Nintendo_-_Game_Boy', gbc: 'Nintendo_-_Game_Boy_Color', gba: 'Nintendo_-_Game_Boy_Advance',
  md: 'Sega_-_Mega_Drive_-_Genesis', sms: 'Sega_-_Master_System_-_Mark_III', n64: 'Nintendo_-_Nintendo_64',
  neogeo: 'SNK_-_Neo_Geo', psx: 'Sony_-_PlayStation',
}

interface Tree { tree: { path: string; mode: string; sha: string }[]; truncated: boolean }

async function tree(repo: string, ref: string): Promise<Tree> {
  const res = await fetch(`https://api.github.com/repos/libretro-thumbnails/${repo}/git/trees/${ref}`, { headers: { 'User-Agent': 'RetroStick-build' } })
  if (!res.ok) throw new Error(`${repo} ${ref}: ${res.status}`)
  return (await res.json()) as Tree
}

for (const [console_, repo] of Object.entries(REPOS)) {
  const root = await tree(repo, 'master')
  const out: Record<string, string[]> = {}
  for (const folder of ['Named_Titles', 'Named_Snaps']) {
    const dir = root.tree.find((e) => e.path === folder)
    const list = dir ? await tree(repo, dir.sha) : { tree: [], truncated: false }
    if (list.truncated) throw new Error(`${repo}/${folder}: la lista llega cortada`)
    out[folder] = list.tree.filter((e) => e.mode !== '120000' && e.path.endsWith('.png')).map((e) => e.path.slice(0, -4))
  }
  writeFileSync(new URL(`../public/db/snaps-${console_}.json`, import.meta.url), JSON.stringify(out))
  console.log(console_, out.Named_Titles.length, out.Named_Snaps.length)
}
