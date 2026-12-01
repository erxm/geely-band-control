import { execFileSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import { join } from 'node:path'

function git(args) {
  return execFileSync('git', ['--no-optional-locks', ...args], {
    encoding: 'utf8',
    maxBuffer: 16 * 1024 * 1024,
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
  })
}

function reason(error) {
  return error.stderr?.toString().trim() || error.message
}

function inspectWorktree(record, baseCommit) {
  const fields = new Map()
  for (const field of record.split('\0')) {
    const space = field.indexOf(' ')
    if (space < 0) fields.set(field, '')
    else fields.set(field.slice(0, space), field.slice(space + 1))
  }

  const row = {
    path: fields.get('worktree'),
    branch: fields.get('branch')?.replace(/^refs\/heads\//, '') ?? null,
    head: fields.get('HEAD') ?? null,
    bare: fields.has('bare'),
    locked: fields.has('locked'),
    prunable: fields.has('prunable'),
    behind: null,
    ahead: null,
    changes: null,
  }
  if (row.bare) return row

  try {
    const counts = git(['rev-list', '--left-right', '--count', baseCommit + '...' + row.head])
    const [behind, ahead] = counts.trim().split(/\s+/).map(Number)
    row.behind = behind
    row.ahead = ahead
    // A missing linked checkout under another worktree could resolve to the parent repository.
    if (!existsSync(join(row.path, '.git'))) throw new Error('工作树缺少 .git，无法读取文件状态')
    const status = git(['-C', row.path, 'status', '--porcelain=v1', '-z', '--no-renames', '--untracked-files=all'])
    row.changes = status.split('\0').filter(Boolean).map(entry => ({
      status: entry.slice(0, 2),
      path: entry.slice(3),
    }))
  } catch (error) {
    row.error = reason(error)
    process.exitCode = 1
  }
  return row
}

const args = process.argv.slice(2)
if (args.length > 1 || args[0] === '--help') {
  console.log('node show-worktrees.mjs [基准引用或提交]（默认 origin/main）')
  process.exitCode = args.length > 1 ? 2 : 0
} else {
  try {
    const ref = args[0] ?? 'origin/main'
    const commit = git(['rev-parse', '--verify', '--end-of-options', ref + '^{commit}']).trim()
    const records = git(['worktree', 'list', '--porcelain', '-z']).split('\0\0').filter(Boolean)
    const worktrees = records.map(record => inspectWorktree(record, commit))
    console.log(JSON.stringify({ base: { ref, commit }, worktrees }, null, 2))
  } catch (error) {
    console.error(reason(error))
    process.exitCode = 1
  }
}
