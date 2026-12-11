import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { describe, test } from 'node:test'
import { fileURLToPath } from 'node:url'

import { lineWith } from './support/ecs-line.js'

const RUN_CHECK = fileURLToPath(new URL('../src/run-check.js', import.meta.url))

const runCheckWith = (args) =>
  spawnSync(process.execPath, [RUN_CHECK, ...args], { encoding: 'utf8' })

describe('run-check', () => {
  test('Should exit 1 and say --logs needs a directory when --logs has none', () => {
    const { status, stderr } = runCheckWith(['--logs'])

    assert.equal(status, 1)
    assert.equal(stderr, '--logs needs a directory\n')
  })

  test('Should exit 1 and say --logs needs a directory when another flag follows it', () => {
    const { status, stderr } = runCheckWith(['--logs', '--verbose'])

    assert.equal(status, 1)
    assert.equal(stderr, '--logs needs a directory\n')
  })

  test('Should exit 1 and write the problem to stderr when the directory holds a line CDP drops a field from', () => {
    const directory = mkdtempSync(join(tmpdir(), 'run-check-'))
    writeFileSync(
      join(directory, 'flat-key.log'),
      `${lineWith({ 'http.request.method': 'GET' })}\n`
    )

    const { status, stdout, stderr } = runCheckWith(['--logs', directory])

    assert.equal(status, 1)
    assert.equal(stdout, '')
    assert.equal(
      stderr,
      'flat-key.log:1 "Request received": dropped http.request.method\n'
    )
  })
})
