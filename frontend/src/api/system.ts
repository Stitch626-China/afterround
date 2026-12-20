/**
 * 系统与存储接口（类型由 contracts/openapi.yaml 生成，禁止手写数据结构）。
 */
import type { components } from './schema'
import { get } from './http'

export type StorageOverview = components['schemas']['StorageOverviewResponse']

/** 数据与本地存储概览（1.29.0）：只读聚合，不读取文件内容。 */
export function getStorageOverview(): Promise<StorageOverview> {
  return get<StorageOverview>('/system/storage')
}
