import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { Id } from './types';

export type VersionResourceType = 'AGENT' | 'SKILL';

export interface ResourceVersionRecord {
  id: string;
  resourceType: VersionResourceType;
  resourceId: string;
  versionNo: number;
  versionLabel: string;
  snapshotJson: string;
  snapshot: Record<string, string>;
  changeSummary: string;
  createBy?: string;
  operatorName?: string;
  createTime: string;
}

export function listResourceVersions(
  resourceType: VersionResourceType,
  resourceId: Id
): AxiosPromise<ResourceVersionRecord[]> {
  return request({
    url: `/multiAgent/version/${resourceType}/${resourceId}`,
    method: 'get'
  });
}

export function rollbackResourceVersion(
  resourceType: VersionResourceType,
  resourceId: Id,
  versionId: Id
): AxiosPromise<ResourceVersionRecord> {
  return request({
    url: `/multiAgent/version/${resourceType}/${resourceId}/rollback/${versionId}`,
    method: 'post',
    headers: { repeatSubmit: false }
  });
}
