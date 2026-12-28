import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type {
  Id,
  ResourceAuth,
  ScopeType,
  Skill,
  SkillForm,
  SkillQuery,
  SkillPackageInspect,
  SkillFileTree,
  SkillFileContent,
  PythonEnvInfo,
  PythonExecResult
} from './types';

export function list(query: SkillQuery): AxiosPromise<PageResult<Skill>> {
  return request({ url: '/multiAgent/skill/list', method: 'get', params: query });
}
export function get(id: Id): AxiosPromise<Skill> {
  return request({ url: `/multiAgent/skill/${id}`, method: 'get' });
}
export function add(data: SkillForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/skill', method: 'post', data });
}
export function update(data: SkillForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/skill', method: 'put', data });
}
export function remove(ids: Id | Id[]): AxiosPromise<void> {
  return request({ url: `/multiAgent/skill/${ids}`, method: 'delete' });
}
export function getAuth(id: Id): AxiosPromise<ResourceAuth[]> {
  return request({ url: `/multiAgent/skill/${id}/auth`, method: 'get' });
}
export function saveAuth(id: Id, data: ResourceAuth[], scopeType?: ScopeType): AxiosPromise<void> {
  return request({ url: `/multiAgent/skill/${id}/auth`, method: 'put', params: scopeType ? { scopeType } : undefined, data });
}

export function inspectPackage(file: File): AxiosPromise<SkillPackageInspect> {
  const data = new FormData();
  data.append('file', file);
  return request({ url: '/multiAgent/skill/package/inspect', method: 'post', data, headers: { repeatSubmit: false } });
}
export function importPackage(data: FormData): AxiosPromise<Skill> {
  return request({ url: '/multiAgent/skill/package/import', method: 'post', data, headers: { repeatSubmit: false } });
}
export function replacePackage(id: Id, file: File): AxiosPromise<Skill> {
  const data = new FormData();
  data.append('file', file);
  return request({
    url: `/multiAgent/skill/${id}/package/replace`,
    method: 'post',
    data,
    headers: { repeatSubmit: false }
  });
}
export function exportPackage(id: Id): Promise<Blob> {
  return request({ url: `/multiAgent/skill/${id}/export`, method: 'get', responseType: 'blob' });
}
export function listFiles(id: Id): AxiosPromise<SkillFileTree> {
  return request({ url: `/multiAgent/skill/${id}/files`, method: 'get' });
}
export function readFile(id: Id, path: string): AxiosPromise<SkillFileContent> {
  return request({ url: `/multiAgent/skill/${id}/file`, method: 'get', params: { path } });
}
export function writeFile(
  id: Id,
  data: { path: string; content: string; expectedSha256?: string }
): AxiosPromise<SkillFileTree> {
  return request({ url: `/multiAgent/skill/${id}/file`, method: 'put', data });
}
export function mkdir(id: Id, data: { path: string; expectedSha256?: string }): AxiosPromise<SkillFileTree> {
  return request({ url: `/multiAgent/skill/${id}/mkdir`, method: 'post', data });
}
export function renameFile(
  id: Id,
  data: { fromPath: string; toPath: string; expectedSha256?: string }
): AxiosPromise<SkillFileTree> {
  return request({ url: `/multiAgent/skill/${id}/file/rename`, method: 'post', data });
}
export function deleteFile(id: Id, path: string, expectedSha256?: string): AxiosPromise<SkillFileTree> {
  return request({ url: `/multiAgent/skill/${id}/file`, method: 'delete', params: { path, expectedSha256 } });
}
export function uploadFile(id: Id, file: File, dirPath?: string, expectedSha256?: string): AxiosPromise<SkillFileTree> {
  const data = new FormData();
  data.append('file', file);
  if (dirPath) data.append('dirPath', dirPath);
  if (expectedSha256) data.append('expectedSha256', expectedSha256);
  return request({
    url: `/multiAgent/skill/${id}/file/upload`,
    method: 'post',
    data,
    headers: { repeatSubmit: false }
  });
}
export function listPythonPackages(): AxiosPromise<PythonEnvInfo> {
  return request({ url: '/multiAgent/skill/python/packages', method: 'get' });
}
export function installPythonPackages(data: {
  specs?: string[];
  requirementsText?: string;
}): AxiosPromise<PythonExecResult> {
  return request({ url: '/multiAgent/skill/python/install', method: 'post', data, timeout: 330000 });
}
export function uninstallPythonPackages(packages: string[]): AxiosPromise<PythonExecResult> {
  return request({ url: '/multiAgent/skill/python/uninstall', method: 'post', data: { packages }, timeout: 150000 });
}
