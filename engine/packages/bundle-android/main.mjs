#!/usr/bin/env node
// Adapted from jackwener/DSH-Android js/packages/bundle-android/main.mjs @ 283a6eafeba171f744951c0d4f3182e47f8f197f (Apache-2.0).
// claude-phone engine entry (the app starts `node [flags] --require android-env.cjs <this>`).
//
// It is dsh's own CLI (`@deepseek-ai/dsh/lib/bin.js --profile android`) plus the app's settings
// layer `$DSH_HOME/android/app-layer.patch.yml` as a `--patch` overlay (highest layer: the app
// wins over the profile patch dsh writes). DSH-Android's plugin-extensions boot bookkeeping
// (crash attribution, safe mode, bundled pnpm) is not shipped: claude-phone installs no
// third-party dsh plugins. Extra argv after this script reaches the booted app unchanged.
import { existsSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'
import { moveFormerSessions } from './former-home.mjs'

const dshHome = process.env.DSH_HOME || join(homedir(), '.dsh')
const overlay = join(dshHome, 'android', 'app-layer.patch.yml')

process.argv = [
  process.argv[0],
  process.argv[1],
  '--profile', 'android',
  ...existsSync(overlay) ? ['--patch', overlay] : [],
  ...process.argv.slice(2),
]
moveFormerSessions(dshHome)
const { runCli } = await import('@deepseek-ai/dsh/lib/bin.js')
await runCli()
