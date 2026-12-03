import { describe, expect, it } from 'vitest'
import { coverUrl } from './names'
import { repoFile, thumbSources } from './thumbs'

const url = coverUrl('Nintendo_-_Game_Boy_Color', 'A & B')
const repo = 'https://raw.githubusercontent.com/libretro-thumbnails/Nintendo_-_Game_Boy_Color/master/Named_Boxarts/A%20%26%20B.png'

describe('thumbSources', () => {
  it('finds the repository file of a libretro cover', () => {
    expect(repoFile(url)).toBe(repo)
  })
  it('tries GitHub first while libretro is down, libretro first once it is back', () => {
    const down = thumbSources(url, false)
    expect(down[0]).toBe(`https://wsrv.nl/?url=${encodeURIComponent(repo)}&w=400&output=webp&q=80`)
    expect(down[1]).toBe(repo.replace('raw.githubusercontent.com', 'rawcdn.githack.com'))
    expect(thumbSources(url, true)[0]).toBe(url)
    expect(down).toHaveLength(4)
  })
  it('leaves other pictures alone', () => {
    const igdb = 'https://images.igdb.com/igdb/image/upload/t_cover_big/x.jpg'
    expect(thumbSources(igdb, false)).toEqual([igdb])
  })
})
