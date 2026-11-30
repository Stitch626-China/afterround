/** 企业性质：后端存契约枚举，前端展示中文。 */
export type OwnershipType = 'SOE' | 'PRIVATE' | 'FOREIGN' | 'JOINT_VENTURE' | 'OTHER'

export const OWNERSHIP_OPTIONS: { value: OwnershipType | ''; label: string }[] = [
  { value: '', label: '未标注' },
  { value: 'SOE', label: '国企' },
  { value: 'PRIVATE', label: '民企' },
  { value: 'FOREIGN', label: '外企' },
  { value: 'JOINT_VENTURE', label: '合资' },
  { value: 'OTHER', label: '其他' },
]

export function ownershipLabel(value?: string | null): string {
  return OWNERSHIP_OPTIONS.find((item) => item.value === (value ?? ''))?.label ?? '未标注'
}
