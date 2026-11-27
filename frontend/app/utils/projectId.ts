export function requireProjectId(value: string | null | undefined) {
  const projectId = value?.trim()
  if (!projectId) throw new Error('请先创建或选择项目与楼层')
  return projectId
}
