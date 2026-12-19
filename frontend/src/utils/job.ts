/**
 * 岗位库与岗位详情共用的状态字典：生命周期与解析状态的文案 / 色调。
 * 与 contracts/openapi.yaml 的 JobPositionStatus 枚举保持一致。
 */
export const JOB_STATUSES = ['SAVED', 'APPLIED', 'INTERVIEWING', 'OFFERED', 'REJECTED'] as const
export const JOB_STATUS_TEXT: Record<string, string> = {
  SAVED: '待跟进',
  APPLIED: '已投递',
  INTERVIEWING: '面试中',
  OFFERED: '录用',
  REJECTED: '淘汰',
}
export const JOB_STATUS_TONE: Record<string, string> = {
  SAVED: 'muted',
  APPLIED: 'primary',
  INTERVIEWING: 'warning',
  OFFERED: 'success',
  REJECTED: 'danger',
}
export const JOB_PARSE_TEXT: Record<string, string> = {
  PENDING: '待解析',
  PROCESSING: '解析中',
  COMPLETED: '已解析',
  FAILED: '解析失败',
}
export const JOB_PARSE_TONE: Record<string, string> = {
  PENDING: 'muted',
  PROCESSING: 'primary',
  COMPLETED: 'success',
  FAILED: 'danger',
}
