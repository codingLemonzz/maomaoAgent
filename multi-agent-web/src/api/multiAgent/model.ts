import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { Id, ModelConfig, ModelForm, ModelOption, ModelQuery, ResourceAuth, ScopeType } from './types';

export function list(query?: ModelQuery): AxiosPromise<PageResult<ModelConfig>> {
  return request({ url: '/multiAgent/model/list', method: 'get', params: query });
}
export function get(id: Id): AxiosPromise<ModelConfig> {
  return request({ url: `/multiAgent/model/${id}`, method: 'get' });
}
// 避免防重复提交拦截器将含密钥的表单写入 sessionStorage。
export function add(data: ModelForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/model', method: 'post', data, headers: { repeatSubmit: false } });
}
export function update(data: ModelForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/model', method: 'put', data, headers: { repeatSubmit: false } });
}
export function remove(ids: Id | Id[]): AxiosPromise<void> {
  return request({ url: `/multiAgent/model/${ids}`, method: 'delete' });
}
export function getAuth(id: Id): AxiosPromise<ResourceAuth[]> {
  return request({ url: `/multiAgent/model/${id}/auth`, method: 'get' });
}
export function saveAuth(id: Id, grants: ResourceAuth[], scopeType?: ScopeType): AxiosPromise<void> {
  return request({ url: `/multiAgent/model/${id}/auth`, method: 'put', params: scopeType ? { scopeType } : undefined, data: grants });
}
export function options(): AxiosPromise<ModelOption[]> {
  return request({ url: '/multiAgent/model/options', method: 'get', silent: true });
}
