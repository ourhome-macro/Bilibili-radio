import type { Track } from '@/types'

export class TrackIndex {
  private ids = new Set<string>()
  private episodes = new Set<string>()
  private legacy = new Set<string>()

  constructor(tracks: Track[]) {
    for (const track of tracks) this.insert(track)
  }

  private insert(track: Track) {
    const episode = `${track.bvid}:${track.cid ?? 'main'}`
    this.episodes.add(episode)
    if (track.trackId) this.ids.add(track.trackId)
    else this.legacy.add(episode)
  }

  has(track: Track): boolean {
    const episode = `${track.bvid}:${track.cid ?? 'main'}`
    return track.trackId ? this.ids.has(track.trackId) || this.legacy.has(episode) : this.episodes.has(episode)
  }

  add(track: Track): boolean {
    if (this.has(track)) return false
    this.insert(track)
    return true
  }
}
