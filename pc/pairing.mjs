import fs from 'node:fs'
import {join} from 'node:path'
import {randomBytes, X509Certificate} from 'node:crypto'
import {execFileSync} from 'node:child_process'

const secret = () => randomBytes(24).toString('hex')

function replace(path, create) {
  const tmp = path + '.' + secret() + '.tmp'
  try {
    const value = create(tmp)
    fs.renameSync(tmp, path)
    return value
  } finally {
    fs.rmSync(tmp, {force:true})
  }
}

export function openPairing(dir, keytool, host, now = Date.now()) {
  const pass = join(dir, 'pass'), pfx = join(dir, 'service.p12'), file = join(dir, 'token')
  const write = path => replace(path, tmp => {
    const value = secret()
    fs.writeFileSync(tmp, value, {flag:'wx', mode:0o600})
    return value
  })
  if (!fs.existsSync(pass) && !fs.existsSync(pfx)) write(pass)
  const key = path => ['-keystore',path,'-storetype','PKCS12','-storepass:file',pass,'-alias','oscanner']
  const read = path => new X509Certificate(execFileSync(keytool, ['-exportcert', ...key(path)]))
  let cert = fs.existsSync(pfx) && read(pfx)
  // The loopback panel serves the code on demand. Do not keep a second plaintext copy.
  fs.rmSync(join(dir, 'pairing'), {force:true})
  if (!cert || Date.parse(cert.validTo) <= now) {
    cert = replace(pfx, tmp => {
      execFileSync(keytool, ['-genkeypair', ...key(tmp), '-keyalg','RSA','-keysize','3072',
        '-validity','730','-dname','CN=Oscanner'], {stdio:'pipe'})
      const generated = read(tmp)
      write(file)
      return generated
    })
  }
  const pin = cert.fingerprint256.replaceAll(':','').toLowerCase()
  let token = fs.existsSync(file) ? fs.readFileSync(file,'utf8') : write(file)
  if (!/^[0-9a-f]{48}$/.test(token)) throw Error('Invalid pairing state')
  return {
    tls: {pfx:fs.readFileSync(pfx),passphrase:fs.readFileSync(pass,'utf8'),minVersion:'TLSv1.2'},
    get token() { return token },
    get code() { return [host,pin,token].join('/') },
    revoke() { token = write(file) }
  }
}
