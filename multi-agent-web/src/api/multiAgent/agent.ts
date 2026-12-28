import type { PageResult } from '@/api/types';
import type { AxiosPromise } from '@/utils/api-types';
import request from '@/utils/request';
import type {
  Agent,
  AgentBinding,
  AgentPublishBo,
  AgentPublishConfig,
  DefaultMainAgentBo,
  DefaultMainAgentRule,
  DefaultMainTargetType,
  AgentForm,
  AgentQuery,
  DiscoverRequest,
  DiscoverVo,
  Id,
  ResourceAuth,
  ScopeType
} from './types';

export function list(query: AgentQuery): AxiosPromise<PageResult<Agent>> {
  return request({ url: '/multiAgent/agent/list', method: 'get', params: query });
}
export function get(id: Id): AxiosPromise<Agent> {
  return request({ url: `/multiAgent/agent/${id}`, method: 'get' });
}
export function add(data: AgentForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/agent', method: 'post', data });
}
export function update(data: AgentForm): AxiosPromise<void> {
  return request({ url: '/multiAgent/agent', method: 'put', data });
}
export function remove(ids: Id | Id[]): AxiosPromise<void> {
  return request({ url: `/multiAgent/agent/${ids}`, method: 'delete' });
}
export function getBindings(id: Id): AxiosPromise<AgentBinding[]> {
  return request({ url: `/multiAgent/agent/${id}/bindings`, method: 'get' });
}
export function saveBindings(id: Id, data: AgentBinding[]): AxiosPromise<void> {
  return request({ url: `/multiAgent/agent/${id}/bindings`, method: 'put', data });
}
export function getAuth(id: Id): AxiosPromise<ResourceAuth[]> {
  return request({ url: `/multiAgent/agent/${id}/auth`, method: 'get' });
}
export function saveAuth(id: Id, data: ResourceAuth[], scopeType?: ScopeType): AxiosPromise<void> {
  return request({ url: `/multiAgent/agent/${id}/auth`, method: 'put', params: scopeType ? { scopeType } : undefined, data });
}
export function listAvailableMain(): AxiosPromise<Agent[]> {
  return request({ url: '/multiAgent/agent/available-main', method: 'get' });
}
export function discover(data: DiscoverRequest): AxiosPromise<DiscoverVo> {
  return request({ url: '/multiAgent/agent/discover', method: 'post', data });
}
export function healthCheck(id: Id): AxiosPromise<DiscoverVo> {
  return request({ url: `/multiAgent/agent/${id}/health`, method: 'post' });
}

export function listDefaultMainRules(targetType?: DefaultMainTargetType): AxiosPromise<DefaultMainAgentRule[]> {
  return request({ url: '/multiAgent/agent/default-main/list', method: 'get', params: { targetType } });
}
export function saveDefaultMainRule(data: DefaultMainAgentBo): AxiosPromise<void> {
  return request({ url: '/multiAgent/agent/default-main', method: 'post', data });
}
export function deleteDefaultMainRule(id: Id): AxiosPromise<void> {
  return request({ url: `/multiAgent/agent/default-main/${id}`, method: 'delete' });
}
export function getPublishConfig(id: Id): AxiosPromise<AgentPublishConfig> {
  return request({ url: `/multiAgent/agent/${id}/publish`, method: 'get' });
}
export function savePublishConfig(id: Id, data: AgentPublishBo): AxiosPromise<AgentPublishConfig> {
  return request({ url: `/multiAgent/agent/${id}/publish`, method: 'put', data });
}
export function rotatePublishKey(id: Id): AxiosPromise<AgentPublishConfig> {
  return request({ url: `/multiAgent/agent/${id}/publish/rotate-key`, method: 'post' });
}
export function revealPublishKey(id: Id): AxiosPromise<{ apiKey: string }> {
  return request({ url: `/multiAgent/agent/${id}/publish/reveal-key`, method: 'get' });
}
