// A semantic-release plugin that builds the signed app. See docs/RELEASES.md.
import { execFileSync } from 'node:child_process'
import { copyFileSync, existsSync, mkdirSync, rmSync } from 'node:fs'

// The app's own key. Phones accept an update only if it has this key.
const KEY = '69f00d13207df2d8f74aed88dc645226af282183d2ff4e7237296c4c7b7a4ff8'
const run = (command, args) => execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'inherit'], maxBuffer: 1 << 28 })

export function verifyConditions() {
  const missing = ['reorgz.jks', 'keystore.properties'].filter((f) => !existsSync(f))
  if (missing.length) throw new Error(`Can't sign the app without ${missing.join(' and ')}. Add the secrets that docs/RELEASES.md lists.`)
}

export function prepare(_, { nextRelease, logger }) {
  logger.log('Building ReOrgz %s', nextRelease.version)
  run('./gradlew', ['--console=plain', ':app:assembleRelease', `-PreleaseVersion=${nextRelease.version}`])
  const app = 'app/build/outputs/apk/release/app-release.apk'
  const tools = `${process.env.ANDROID_HOME}/build-tools/36.0.0`
  if (!run(`${tools}/apksigner`, ['verify', '--print-certs', app]).includes(KEY)) throw new Error('The app has the wrong signing key, so phones would refuse the update.')
  if (!run(`${tools}/aapt2`, ['dump', 'badging', app]).includes(`versionName='${nextRelease.version}'`)) throw new Error('The app has the wrong version.')
  rmSync('build/release', { recursive: true, force: true })
  mkdirSync('build/release', { recursive: true })
  copyFileSync(app, `build/release/reorgz-${nextRelease.version}.apk`)
}
