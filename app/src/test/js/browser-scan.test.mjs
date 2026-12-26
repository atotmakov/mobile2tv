import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'

const file = new URL('../../main/java/app/mobile2tv/Browser.kt', import.meta.url)
const source = readFileSync(file, 'utf8').match(/const val VIDEO_SCAN = """([\s\S]*?)"""/)[1]
const video = (name, width) => ({
  currentSrc: 'https://cdn.example.org/watermarks/video/' + name + '.mp4',
  clientWidth: width,
  clientHeight: width * 9 / 16,
  querySelectorAll: () => []
})

function scan(videos, storyblocks) {
  const document = { querySelectorAll(selector) {
    assert.equal(selector, 'video')
    return videos
  } }
  const result = runInNewContext(source + '(' + storyblocks + ')', { document }, { timeout: 1000 })
  return JSON.parse(JSON.stringify(result))
}

test('Storyblocks selects the largest displayed video, ignoring related clips', () => {
  const main = video('main', 740)
  const videos = [video('related', 240), main, video('hidden', 0)]
  assert.deepEqual(scan(videos, true), [[main.currentSrc, '']])
  assert.equal(scan(videos, false).length, 3)
})

test('a protected main player never falls back to a related preview', () => {
  const main = { ...video('main', 740), mediaKeys: {} }
  assert.deepEqual(scan([video('related', 240), main], true), [])
})

test('later searches see dynamically added source tags on the current page', () => {
  const videos = []
  assert.deepEqual(scan(videos, false), [])
  const src = 'https://cdn.example.org/play?x=1&y=2'
  videos.push({ querySelectorAll: () => [{ src, type: 'video/mp4' }] })
  assert.deepEqual(scan(videos, false), [[src, 'video/mp4']])
  assert.deepEqual(scan([], false), [])
})
