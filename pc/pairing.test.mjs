import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import {join} from 'node:path'
import {openPairing} from './pairing.mjs'

test('revocation survives restart and certificate renewal invalidates old pairings', t => {
  const dir = fs.mkdtempSync(join(os.tmpdir(), 'oscanner-test-'))
  t.after(() => fs.rmSync(dir, {recursive:true,force:true}))
  const tool = process.platform === 'win32' ? 'keytool.exe' : 'keytool'
  const keytool = process.env.JAVA_HOME ? join(process.env.JAVA_HOME,'bin',tool) : tool
  const open = now => openPairing(dir,keytool,'192.168.1.1',now)
  const first = open(), code = first.code
  assert.match(code, /^192\.168\.1\.1\/[a-f0-9]{64}\/[a-f0-9]{48}$/)
  fs.writeFileSync(join(dir,'pairing'), code)
  assert.equal(open().code, code)
  assert.equal(fs.existsSync(join(dir,'pairing')), false)
  first.revoke()
  assert.notEqual(first.code, code)
  assert.equal(open().code, first.code)
  const renewed = open(Date.now()+731*86400000)
  assert.notEqual(renewed.token, first.token)
  assert.notEqual(renewed.code.split('/')[1], code.split('/')[1])
  assert.equal(open().code, renewed.code)
})
