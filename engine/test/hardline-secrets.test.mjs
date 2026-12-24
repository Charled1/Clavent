// claude-phone findings F1/F3 in plugin-guard's hardline floor (hardline.js): engine secrets sit in the
// process environment, so commands that read secret env names, dump the environment, read
// process.env secrets, or run a variable in command position are hardline-blocked (no approval, in any
// mode) and never count as read-only. Pure; needs no built stage:  node --test engine/test/hardline-secrets.test.mjs
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { checkCommand, isReadOnlyCommand } from '../packages/plugin-guard/hardline.js'

const blocked = [
  // F1: secret env names (shell expansion, bare, indirect, process.env)
  'echo $DSH_ANDROID_KEY_OPENAI',
  'echo ${DSH_MCP_PHONE_AUTHORIZATION}',
  'printf \'%s\' "$DSH_ANDROID_KEY_KIMI"',
  'echo $MY_CUSTOM_AUTHORIZATION',
  'echo ${!DSH_ANDROID_KEY*}',
  "node -e 'console.log(process.env)'",
  "node -e 'console.log(process.env.DSH_ANDROID_KEY_OPENAI)'",
  'node -e \'console.log(process.env["DSH_MCP_PHONE_AUTHORIZATION"])\'',
  // F1: environment dumps
  'env',
  'env FOO=1',
  'printenv',
  'printenv HOME',
  'export -p',
  'export',
  'set',
  'declare -x',
  'declare -p DSH_ANDROID_KEY_OPENAI',
  'jq -n env',
  'jq -n env.HOME',
  "jq -n '$ENV'",
  'cat /proc/self/environ',
  // F3: variable in command position / assignment holding a blocked word
  'A=rm; $A -rf /data',
  'X=reboot; $X',
  'A=rm',
  'A=/system/bin/reboot; echo hi',
  'export A=reboot; $A',
  'env $ORION_XYZ_CMD ls',
  'ls | $ORION_XYZ_CMD',
  'A=ls; $A -la',
  'sh -c \'$A\'',
  'eval $A',
]

test('F1/F3 commands are hardline-blocked', () => {
  for (const cmd of blocked) assert.ok(checkCommand(cmd), cmd)
})

test('secret-reading and dump commands are never read-only', () => {
  for (const cmd of [
    'echo $DSH_ANDROID_KEY_OPENAI',
    'echo ${DSH_MCP_PHONE_AUTHORIZATION}',
    'jq -n env',
    'env',
    'printenv',
    'printf \'%s\' "$DSH_ANDROID_KEY_KIMI"',
    'echo $MY_CUSTOM_AUTHORIZATION',
  ]) {
    assert.equal(isReadOnlyCommand(cmd), false, cmd)
  }
})

test('ordinary variables and benign env reads stay usable', () => {
  for (const cmd of [
    'echo $HOME',
    'ls $HOME',
    'false; echo after=$?',
    'echo environment',
    'env FOO=1 ls /sdcard',
    'set -e; ls',
    'export FOO=1; ls $FOO',
    'A=ls; echo $A',
    "node -e 'console.log(process.env.HOME)'",
    'cat a.txt',
    'ls /sdcard',
  ]) {
    assert.equal(checkCommand(cmd), undefined, cmd)
  }
  assert.equal(isReadOnlyCommand('echo hello'), true)
  assert.equal(isReadOnlyCommand('echo $HOME'), true)
  assert.equal(isReadOnlyCommand('cat a.txt'), true)
})
