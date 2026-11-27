import assert from 'node:assert/strict'
import { requireProjectId } from '../app/utils/projectId.ts'

assert.equal(requireProjectId('DEV-OFFICE-FLOOR-1'), 'DEV-OFFICE-FLOOR-1')
assert.throws(() => requireProjectId(''), /请先创建或选择项目与楼层/)
assert.throws(() => requireProjectId('   '), /请先创建或选择项目与楼层/)

console.log('project id guard tests passed')
