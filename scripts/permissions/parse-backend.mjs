import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const repoRoot = path.resolve(__dirname, '../..')

const permissionJavaPath = path.join(
  repoRoot,
  'backend/src/main/java/com/inspection/platform/user/Permission.java',
)
/** @returns {Record<string, string>} e.g. TASK_VIEW -> task:view */
export function parsePermissionEnum(source) {
  const map = {}
  for (const match of source.matchAll(/^\s+(\w+)\("([^"]+)"\)/gm)) {
    map[match[1]] = match[2]
  }
  if (!Object.keys(map).length) {
    throw new Error('无法解析 Permission.java')
  }
  return map
}

/** @returns {string[]} sorted permission values */
export function parseAllPermissionValues(source) {
  const map = parsePermissionEnum(source)
  return Object.values(map).sort()
}

export function loadBackendPermissionManifest() {
  const source = fs.readFileSync(permissionJavaPath, 'utf8')
  return { source: 'backend', permissions: parseAllPermissionValues(source) }
}
