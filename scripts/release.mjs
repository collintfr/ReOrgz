// A semantic-release plugin that signs the app. See docs/RELEASES.md.
import { execFileSync } from 'node:child_process'
import { appendFileSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'

const run = (command, args, more) => execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'], maxBuffer: 1 << 28, ...more })

const UNSIGNED = 'build/unsigned/app-release-unsigned.apk'

export function verifyConditions(_, { options }) {
  // A dry run only finds the next version, so it needs no key.
  if (options.dryRun) return
  const missing = ['reorgz.jks', 'keystore.properties'].filter((f) => !existsSync(f))
  if (missing.length) throw new Error(`Can't sign the app without ${missing.join(' and ')}. Run: nix run .#setup-key`)
}

const tools = `${process.env.ANDROID_HOME}/build-tools/36.0.0`
function keyOf(app) {
  const key = run(`${tools}/apksigner`, ['verify', '--print-certs', app]).match(/certificate SHA-256 digest: ([0-9a-f]{64})/)
  if (!key) throw new Error(`${app} isn't signed.`)
  return key[1]
}

/** Phones accept an update only if it has the same key as the app they have. */
export async function checkKey(app, lastVersion, base = 'https://github.com/collintfr/ReOrgz/releases/download') {
  if (!lastVersion || process.env.ALLOW_NEW_KEY === 'true') return
  const answer = await fetch(`${base}/v${lastVersion}/reorgz-${lastVersion}.apk`)
  if (!answer.ok) throw new Error(`Can't download version ${lastVersion} to compare its key. GitHub answered ${answer.status}.`)
  mkdirSync('build', { recursive: true })
  writeFileSync('build/last-release.apk', Buffer.from(await answer.arrayBuffer()))
  if (keyOf(app) !== keyOf('build/last-release.apk')) throw new Error('This app has a different key from the last release, so phones would refuse the update. See docs/RELEASES.md.')
}

/** Tells the other jobs on GitHub the next version. */
export function verifyRelease(_, { nextRelease, options }) {
  if (options.dryRun && process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `next=${nextRelease.version}\n`)
}

/** Android's own tool signs. The passwords never show in the list of running programs. */
function sign(from, to) {
  const lines = readFileSync('keystore.properties', 'utf8').split(/\r?\n/).filter((line) => line.includes('='))
  const settings = Object.fromEntries(lines.map((line) => [line.slice(0, line.indexOf('=')).trim(), line.slice(line.indexOf('=') + 1).trim()]))
  const env = { ...process.env, STORE_PASSWORD: settings.storePassword, KEY_PASSWORD: settings.keyPassword }
  const passwords = ['--ks-pass', 'env:STORE_PASSWORD', '--key-pass', 'env:KEY_PASSWORD']
  run(`${tools}/apksigner`, ['sign', '--ks', settings.storeFile, '--ks-key-alias', settings.keyAlias, ...passwords, '--v2-signing-enabled', 'true', '--v4-signing-enabled', 'false', '--out', to, from], { env })
}

export async function prepare(_, { lastRelease, nextRelease, logger }) {
  logger.log('Signing ReOrgz %s', nextRelease.version)
  rmSync('build/release', { recursive: true, force: true })
  mkdirSync('build/release', { recursive: true })
  const app = `build/release/reorgz-${nextRelease.version}.apk`
  sign(UNSIGNED, app)
  await checkKey(app, lastRelease?.version)
  if (!run(`${tools}/aapt2`, ['dump', 'badging', app]).includes(`versionName='${nextRelease.version}'`)) throw new Error('The app has the wrong version.')
}
