// A semantic-release plugin that builds the signed app. See docs/RELEASES.md.
import { execFileSync } from 'node:child_process'
import { copyFileSync, existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'

const run = (command, args) => execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'], maxBuffer: 1 << 28 })

export function verifyConditions() {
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

export async function prepare(_, { lastRelease, nextRelease, logger }) {
  logger.log('Building ReOrgz %s', nextRelease.version)
  run('./gradlew', ['--console=plain', ':app:assembleRelease', `-PreleaseVersion=${nextRelease.version}`])
  const app = 'app/build/outputs/apk/release/app-release.apk'
  await checkKey(app, lastRelease?.version)
  if (!run(`${tools}/aapt2`, ['dump', 'badging', app]).includes(`versionName='${nextRelease.version}'`)) throw new Error('The app has the wrong version.')
  rmSync('build/release', { recursive: true, force: true })
  mkdirSync('build/release', { recursive: true })
  copyFileSync(app, `build/release/reorgz-${nextRelease.version}.apk`)
}
