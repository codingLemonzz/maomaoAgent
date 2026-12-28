import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type { DiscoverVo, Id, McpQuery, McpServer, McpServerForm, ResourceAuth, ScopeType } from './types';

export function list(query: McpQuery): AxiosPromise<PageResult<McpServer>> {
  return request({ url: '/multiAgent/mcp/list', method: 'get', params: query });
}
export function get(id: Id): AxiosPromise<McpServer> {
  return request({ url: `/multiAgent/mcp/${id}`, method: 'get' });
}
export function add(data: McpServerForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/mcp', method: 'post', data });
}
export function update(data: McpServerForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/mcp', method: 'put', data });
}
export function remove(ids: Id | Id[]): AxiosPromise<void> {
  return request({ url: `/multiAgent/mcp/${ids}`, method: 'delete' });
}
export function getAuth(id: Id): AxiosPromise<ResourceAuth[]> {
  return request({ url: `/multiAgent/mcp/${id}/auth`, method: 'get' });
}
export function saveAuth(id: Id, data: ResourceAuth[], scopeType?: ScopeType): AxiosPromise<void> {
  return request({ url: `/multiAgent/mcp/${id}/auth`, method: 'put', params: scopeType ? { scopeType } : undefined, data });
}
export function discover(id: Id): AxiosPromise<DiscoverVo> {
  return request({ url: `/multiAgent/mcp/${id}/discover`, method: 'post' });
}
