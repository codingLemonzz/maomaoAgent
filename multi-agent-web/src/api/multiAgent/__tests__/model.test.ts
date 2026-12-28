import { beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/request';
import type { ModelForm, ModelQuery, ResourceAuth } from '../types';
import * as model from '../model';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

const id = '1769000000000000010';
const form: ModelForm = {
  modelCode: 'qwen-27b',
  modelName: '研发模型',
  provider: 'qwen',
  baseUrl: 'https://example.com/v1',
  contextWindow: 131072,
  scopeType: 'DEPT',
  isDefault: '1'
};

describe('模型管理 API', () => {
  beforeEach(() => vi.clearAllMocks());

  it('列表透传分页和全部筛选条件，也允许不传查询参数', () => {
    const query: ModelQuery = {
      pageNum: 2,
      pageSize: 20,
      modelName: '研发',
      modelCode: 'qwen-27b',
      provider: 'qwen',
      scopeType: 'DEPT',
      status: '0'
    };
    model.list(query);
    model.list();
    expect(request).toHaveBeenNthCalledWith(1, { url: '/multiAgent/model/list', method: 'get', params: query });
    expect(request).toHaveBeenNthCalledWith(2, { url: '/multiAgent/model/list', method: 'get', params: undefined });
  });

  it('详情和可选模型分别使用 ID 和 options 路径', () => {
    model.get(id);
    model.options();
    expect(request).toHaveBeenNthCalledWith(1, { url: `/multiAgent/model/${id}`, method: 'get' });
    expect(request).toHaveBeenNthCalledWith(2, { url: '/multiAgent/model/options', method: 'get', silent: true });
  });

  it('新增与编辑按原表单提交，禁用会把密钥写入会话缓存的重复提交检查', () => {
    const create = { ...form, apiKeyEnc: 'test-only' };
    const edit = { ...form, id, clearApiKey: true };
    model.add(create);
    model.update(edit);
    const headers = { repeatSubmit: false };
    expect(request).toHaveBeenNthCalledWith(1, { url: '/multiAgent/model', method: 'post', data: create, headers });
    expect(request).toHaveBeenNthCalledWith(2, { url: '/multiAgent/model', method: 'put', data: edit, headers });
  });

  it('删除单条和批量模型时保留原始长整型字符串', () => {
    model.remove(id);
    model.remove([id, 42]);
    expect(request).toHaveBeenNthCalledWith(1, { url: `/multiAgent/model/${id}`, method: 'delete' });
    expect(request).toHaveBeenNthCalledWith(2, { url: `/multiAgent/model/${id},42`, method: 'delete' });
  });

  it('读取和保存部门、角色及员工授权，支持清空', () => {
    const grants: ResourceAuth[] = [
      { targetType: 'DEPT', targetId: 3 },
      { targetType: 'ROLE', targetId: 4 },
      { targetType: 'USER', targetId: '1769000000000000011' }
    ];
    const url = `/multiAgent/model/${id}/auth`;
    model.getAuth(id);
    model.saveAuth(id, grants);
    model.saveAuth(id, []);
    expect(request).toHaveBeenNthCalledWith(1, { url, method: 'get' });
    expect(request).toHaveBeenNthCalledWith(2, { url, method: 'put', data: grants });
    expect(request).toHaveBeenNthCalledWith(3, { url, method: 'put', data: [] });
  });
});
