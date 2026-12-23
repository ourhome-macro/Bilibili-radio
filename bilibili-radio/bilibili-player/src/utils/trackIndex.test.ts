import { expect, it } from 'vitest'
import { TrackIndex } from './trackIndex'

const episode = { bvid: 'BV1Q541167Qg', cid: 1, title: '第一集', owner: '', cover: '', duration: 30 }

it('checks likes by episode and respects distinct track IDs on the same page', () => {
  const first = { ...episode, trackId: 'segment-one' }
  const index = new TrackIndex([first])
  expect(index.has(episode)).toBe(true)
  expect(index.has({ ...episode, cid: 2 })).toBe(false)
  expect(index.has({ ...episode, trackId: 'segment-two' })).toBe(false)
  expect(index.add(first)).toBe(false)
  expect(index.add({ ...episode, cid: 2 })).toBe(true)
  expect(index.has({ ...episode, cid: 2, trackId: 'legacy-match' })).toBe(true)
})
