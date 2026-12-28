import { EditorView } from '@codemirror/view';
import { UploadFilled, Refresh } from '@element-plus/icons-vue';
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus';
// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, ref, type Component } from 'vue';
import request from '@/utils/request';
import CodeMirrorEditor from '@/views/multiAgent/skill/components/CodeMirrorEditor.vue';
import PythonDepsDialog from '@/views/multiAgent/skill/components/PythonDepsDialog.vue';
import SkillIdeDialog from '@/views/multiAgent/skill/components/SkillIdeDialog.vue';
import SkillZipImportDialog from '@/views/multiAgent/skill/components/SkillZipImportDialog.vue';
import {
  buildFileTree,
  detectLanguage,
  formatFileSize,
  isDirty,
  isProtectedPythonPackage,
  isProtectedSkillFile,
  isValidRelativePath,
  parseRequirements,
  validateSkillZip
} from '@/views/multiAgent/skill/skillIdeHelpers';
import type { Skill, SkillFileEntry, SkillFileTree, SkillPackageInspect } from '../types';
import * as api from '../skill';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));
vi.mock('@/utils/save', () => ({ saveBlob: vi.fn() }));

const id = '1769000000000000010';
const entry = (path: string, directory = false): SkillFileEntry => ({
  path,
  size: 10,
  directory,
  text: !directory,
  script: path.endsWith('.py')
});
const skill: Skill = { id, skillKey: 'test-skill', skillName: '测试技能', version: '2.0.0', skillMdContent: '# 技能' };
const fileTree: SkillFileTree = {
  skillId: id,
  skillKey: skill.skillKey,
  packageSha256: 'hash-1',
  hasScripts: '1',
  packageSize: 1024,
  requirements: ['requests>=2.31.0'],
  files: [
    entry('SKILL.md'),
    entry('scripts/main.py'),
    entry('requirements.txt'),
    entry('assets/chart.png'),
    { ...entry('data.bin'), text: false }
  ]
};
const inspection: SkillPackageInspect = {
  skillKey: skill.skillKey,
  skillName: skill.skillName,
  version: '3.0.0',
  description: '描述',
  whenToUse: '分析数据时',
  skillMdContent: '# 新技能',
  suggestedRiskLevel: 'MEDIUM',
  hasScripts: true,
  packageSize: 2048,
  packageSha256: 'hash-zip',
  existingSkillId: id,
  existingVersion: '2.0.0',
  requirements: ['requests>=2.31.0'],
  files: fileTree.files
};
const environment = {
  pythonVersion: '3.12.2',
  venvPath: '/sandbox/venv',
  indexUrl: 'https://mirror.example/simple',
  ready: true,
  packages: [
    { name: 'pip', version: '24.0' },
    { name: 'setuptools', version: '70' },
    { name: 'wheel', version: '0.44' },
    { name: 'requests', version: '2.32' }
  ]
};
const mounted: ReturnType<typeof createApp>[] = [];
async function settle() {
  for (let i = 0; i < 6; i++) {
    await Promise.resolve();
    await nextTick();
  }
  await new Promise(resolve => setTimeout(resolve, 0));
  await nextTick();
}
function mount(component: Component, props = {}) {
  const instance = ref();
  const host = document.createElement('div');
  document.body.append(host);
  const app = createApp({ render: () => h(component, { ...props, ref: instance }) });
  app.use(ElementPlus);
  app.component('UploadFilled', UploadFilled);
  app.component('Refresh', Refresh);
  app.directive('hasPermi', {});
  app.mount(host);
  mounted.push(app);
  return { instance, host };
}
function button(text: string) {
  const found = [...document.querySelectorAll<HTMLButtonElement>('button')].find(
    item => item.textContent?.trim() === text
  );
  expect(found, `应显示按钮 ${text}`).toBeTruthy();
  return found!;
}
async function inputValue(input: HTMLInputElement | HTMLTextAreaElement, value: string) {
  input.value = value;
  input.dispatchEvent(new Event('input', { bubbles: true }));
  await settle();
}
async function selectFile(input: HTMLInputElement, file: File) {
  Object.defineProperty(input, 'files', { value: [file], configurable: true });
  input.dispatchEvent(new Event('change', { bubbles: true }));
  await settle();
}
function editor(path: string) {
  const content = document.querySelector(`[aria-label="编辑 ${path}"] .cm-content`)!;
  expect(content).toBeTruthy();
  return EditorView.findFromDOM(content as HTMLElement)!;
}
beforeEach(() => {
  vi.clearAllMocks();
  vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => undefined }));
  vi.spyOn(ElMessage, 'warning').mockImplementation(() => ({ close: () => undefined }));
  vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm');
  vi.spyOn(ElMessageBox, 'prompt').mockResolvedValue({ value: 'new.txt', action: 'confirm' });
  let currentHash = 'hash-1';
  vi.mocked(request).mockImplementation(async (config: any) => {
    if (config.url.endsWith('/package/inspect')) return { data: structuredClone(inspection) };
    if (config.url.endsWith('/python/packages')) return { data: structuredClone(environment) };
    if (config.url.endsWith('/python/install') || config.url.endsWith('/python/uninstall'))
      return {
        data: {
          ok: true,
          exitCode: 0,
          stdout: 'Successfully installed requests',
          stderr: '',
          packages: environment.packages
        }
      };
    if (config.url.endsWith('/files')) return { data: { ...structuredClone(fileTree), packageSha256: currentHash } };
    if (config.method === 'get' && config.url.endsWith('/file')) {
      const path = config.params.path;
      const binary = path.endsWith('.png') || path.endsWith('.bin');
      return {
        data: {
          path,
          size: 10,
          text: !binary,
          binary,
          content: path.endsWith('requirements.txt')
            ? 'requests>=2.31.0\n# comment'
            : path.endsWith('.py')
              ? 'print("hello")'
              : '# 技能',
          mimeType: path.endsWith('.png') ? 'image/png' : binary ? 'application/octet-stream' : 'text/plain',
          base64Preview: path.endsWith('.png') ? 'data:image/png;base64,aGVsbG8=' : null,
          packageSha256: currentHash
        }
      };
    }
    if (config.url.endsWith('/export')) return new Blob(['zip'], { type: 'application/zip' });
    if (config.url.endsWith('/package/import') || config.url.endsWith('/package/replace')) return { data: skill };
    currentHash = 'hash-2';
    return { data: { ...structuredClone(fileTree), packageSha256: currentHash } };
  });
});
afterEach(() => {
  for (const app of mounted.splice(0)) app.unmount();
  document.body.innerHTML = '';
  vi.restoreAllMocks();
});

describe('Skill IDE API 合约', () => {
  it('ZIP 预检、导入、替换使用 multipart，保留长 ID 并关闭错误的 FormData 重复判断', () => {
    const file = new File(['zip'], 'skill.zip');
    const form = new FormData();
    form.append('file', file);
    form.append('overwrite', 'true');
    api.inspectPackage(file);
    api.importPackage(form);
    api.replacePackage(id, file);
    const calls = vi.mocked(request).mock.calls.map(([config]) => config as any);
    expect(calls.map(config => [config.url, config.method])).toEqual([
      ['/multiAgent/skill/package/inspect', 'post'],
      ['/multiAgent/skill/package/import', 'post'],
      [`/multiAgent/skill/${id}/package/replace`, 'post']
    ]);
    for (const config of calls) {
      expect(config.data).toBeInstanceOf(FormData);
      expect(config.data.get('file').name).toBe('skill.zip');
      expect(config.headers.repeatSubmit).toBe(false);
    }
    expect(calls[1].data).toBe(form);
  });
  it('导出返回 blob，文件树和读取透传路径', () => {
    api.exportPackage(id);
    api.listFiles(id);
    api.readFile(id, 'scripts/main.py');
    expect(request).toHaveBeenNthCalledWith(1, {
      url: `/multiAgent/skill/${id}/export`,
      method: 'get',
      responseType: 'blob'
    });
    expect(request).toHaveBeenNthCalledWith(2, { url: `/multiAgent/skill/${id}/files`, method: 'get' });
    expect(request).toHaveBeenNthCalledWith(3, {
      url: `/multiAgent/skill/${id}/file`,
      method: 'get',
      params: { path: 'scripts/main.py' }
    });
  });
  it('文件写入、建目录、重命名和删除全部传递乐观锁', () => {
    const write = { path: 'a.txt', content: '你好', expectedSha256: 'hash-1' };
    const directory = { path: 'scripts', expectedSha256: 'hash-1' };
    const rename = { fromPath: 'a.txt', toPath: 'b.txt', expectedSha256: 'hash-1' };
    api.writeFile(id, write);
    api.mkdir(id, directory);
    api.renameFile(id, rename);
    api.deleteFile(id, 'b.txt', 'hash-1');
    expect(request).toHaveBeenNthCalledWith(1, { url: `/multiAgent/skill/${id}/file`, method: 'put', data: write });
    expect(request).toHaveBeenNthCalledWith(2, {
      url: `/multiAgent/skill/${id}/mkdir`,
      method: 'post',
      data: directory
    });
    expect(request).toHaveBeenNthCalledWith(3, {
      url: `/multiAgent/skill/${id}/file/rename`,
      method: 'post',
      data: rename
    });
    expect(request).toHaveBeenNthCalledWith(4, {
      url: `/multiAgent/skill/${id}/file`,
      method: 'delete',
      params: { path: 'b.txt', expectedSha256: 'hash-1' }
    });
  });
  it('文件上传传递目录和哈希，可省略可选字段', () => {
    const file = new File(['a'], 'a.txt');
    api.uploadFile(id, file, 'references', 'hash-1');
    api.uploadFile(id, file);
    const first = vi.mocked(request).mock.calls[0][0] as any;
    const second = vi.mocked(request).mock.calls[1][0] as any;
    expect(first.url).toBe(`/multiAgent/skill/${id}/file/upload`);
    expect(first.method).toBe('post');
    expect(first.data.get('file').name).toBe('a.txt');
    expect(first.data.get('dirPath')).toBe('references');
    expect(first.data.get('expectedSha256')).toBe('hash-1');
    expect(second.data.has('dirPath')).toBe(false);
    expect(second.data.has('expectedSha256')).toBe(false);
  });
  it('Python API 请求体及安装、卸载超时与后端一致', () => {
    api.listPythonPackages();
    api.installPythonPackages({ requirementsText: 'requests' });
    api.installPythonPackages({ specs: ['pandas'] });
    api.uninstallPythonPackages(['requests']);
    expect(request).toHaveBeenNthCalledWith(1, { url: '/multiAgent/skill/python/packages', method: 'get' });
    expect(request).toHaveBeenNthCalledWith(2, {
      url: '/multiAgent/skill/python/install',
      method: 'post',
      data: { requirementsText: 'requests' },
      timeout: 330000
    });
    expect(request).toHaveBeenNthCalledWith(3, {
      url: '/multiAgent/skill/python/install',
      method: 'post',
      data: { specs: ['pandas'] },
      timeout: 330000
    });
    expect(request).toHaveBeenNthCalledWith(4, {
      url: '/multiAgent/skill/python/uninstall',
      method: 'post',
      data: { packages: ['requests'] },
      timeout: 150000
    });
  });
});

describe('技能文件纯逻辑', () => {
  it('补齐隐式目录、去重、每层目录优先并按名称排序', () => {
    const tree = buildFileTree([
      entry('z.txt'),
      entry('b/z.py'),
      entry('b/a.py'),
      entry('a.txt'),
      entry('b/', true),
      entry('a/empty/', true),
      entry('b/a.py')
    ]);
    expect(tree.map(node => node.name)).toEqual(['a', 'b', 'a.txt', 'z.txt']);
    expect(tree[0].children?.[0]).toMatchObject({ path: 'a/empty', directory: true, children: [] });
    expect(tree[1].children?.map(node => node.name)).toEqual(['a.py', 'z.py']);
    expect(buildFileTree([entry('../escape'), entry('/absolute')])).toEqual([]);
  });
  it.each([
    ['main.py', 'python'],
    ['SKILL.md', 'markdown'],
    ['a.JSON', 'json'],
    ['a.yml', 'yaml'],
    ['a.yaml', 'yaml'],
    ['a.js', 'javascript'],
    ['a.mjs', 'javascript'],
    ['a.cjs', 'javascript'],
    ['a.ts', 'typescript'],
    ['a.tsx', 'typescript'],
    ['requirements.txt', 'text'],
    ['run.sh', 'text']
  ])('检测语言 %s', (path, language) => expect(detectLanguage(path)).toBe(language));
  it.each(['../a', '/tmp/a', 'a/../b', 'a//b', 'a\\b', './a', 'a\u0000b', 'a\nb', 'C:/a', ' a', 'a/', ''])(
    '拒绝非法相对路径 %j',
    path => expect(isValidRelativePath(path)).toBe(false)
  );
  it('允许正常路径，限制路径长度并保护根 SKILL.md', () => {
    expect(isValidRelativePath('scripts/分析.py')).toBe(true);
    expect(isValidRelativePath('x'.repeat(241))).toBe(false);
    expect(isProtectedSkillFile('SKILL.md')).toBe(true);
    expect(isProtectedSkillFile('docs/SKILL.md')).toBe(false);
    expect(isDirty({ content: 'a', savedContent: 'a' })).toBe(false);
    expect(isDirty({ content: 'b', savedContent: 'a' })).toBe(true);
    expect(isDirty({ content: null, savedContent: '' })).toBe(false);
  });
  it('解析注释、空行、版本约束、extras、环境标记，并报告无效行', () => {
    const parsed = parseRequirements(
      '# comment\r\n\nrequests>=2.31.0,<3\nuvicorn[standard]==0.30\nfoo; python_version >= "3.10"\n-r other.txt\nhttps://example.com/pkg.whl\n../pkg\nname @ url'
    );
    expect(parsed.specs).toEqual(['requests>=2.31.0,<3', 'uvicorn[standard]==0.30', 'foo; python_version >= "3.10"']);
    expect(parsed.ignoredLines).toBe(2);
    expect(parsed.invalidLines).toEqual([6, 7, 8, 9]);
  });
  it('ZIP 限制和文件大小展示', () => {
    expect(validateSkillZip(new File(['x'], 'skill.ZIP'))).toBeUndefined();
    expect(validateSkillZip(new File(['x'], 'skill.md'))).toContain('.zip');
    expect(validateSkillZip({ name: 'a.zip', size: 20 * 1024 * 1024 + 1 } as File)).toContain('20MB');
    expect(validateSkillZip(new File([], 'a.zip'))).toContain('不能为空');
    expect(formatFileSize(10)).toBe('10 B');
    expect(formatFileSize(1024)).toBe('1.0 KB');
    expect(formatFileSize(1048576)).toBe('1.0 MB');
    expect(['pip', 'PIP', 'setuptools', 'wheel'].every(isProtectedPythonPackage)).toBe(true);
    expect(isProtectedPythonPackage('requests')).toBe(false);
  });
});

describe('ZIP 导入对话框', () => {
  it('预检后显示文件树和版本冲突，覆盖导入并可跳转依赖安装', async () => {
    const imported = vi.fn();
    const installDeps = vi.fn();
    const { instance } = mount(SkillZipImportDialog, { onImported: imported, onInstallDeps: installDeps });
    await instance.value.open();
    await settle();
    await selectFile(document.querySelector('input[type=file]')!, new File(['zip'], 'test.zip'));
    expect(document.body.textContent).toContain('现有版本 2.0.0 → 新版本 3.0.0');
    expect(document.body.textContent).toContain('main.py');
    expect(document.body.textContent).toContain('含可执行脚本');
    const checkbox = document.querySelector('.el-checkbox input') as HTMLInputElement;
    checkbox.click();
    await settle();
    button('确认导入').click();
    await settle();
    const config = vi.mocked(request).mock.calls.find(([config]) => config.url.endsWith('/package/import'))![0] as any;
    expect(config.data.get('overwrite')).toBe('true');
    expect(config.data.get('skillKey')).toBe(skill.skillKey);
    expect(config.data.get('riskLevel')).toBe('MEDIUM');
    expect(imported).toHaveBeenCalledOnce();
    expect(installDeps).toHaveBeenCalledWith('requests>=2.31.0');
  });
  it('另存必须改标识，修改后提交 overwrite=false', async () => {
    const { instance } = mount(SkillZipImportDialog);
    await instance.value.open();
    await settle();
    await selectFile(document.querySelector('input[type=file]')!, new File(['zip'], 'test.zip'));
    const radios = document.querySelectorAll<HTMLInputElement>('.el-alert input[type=radio]');
    radios[1].click();
    await settle();
    button('确认导入').click();
    await settle();
    expect(document.body.textContent).toContain('请修改技能标识');
    expect(vi.mocked(request).mock.calls.some(([config]) => config.url.endsWith('/package/import'))).toBe(false);
    const key = document.querySelector('.el-form-item:nth-child(2) input') as HTMLInputElement;
    await inputValue(key, 'another-skill');
    button('确认导入').click();
    await settle();
    const config = vi.mocked(request).mock.calls.find(([config]) => config.url.endsWith('/package/import'))![0] as any;
    expect(config.data.get('overwrite')).toBe('false');
    expect(config.data.get('skillKey')).toBe('another-skill');
  });
  it('非法 ZIP 在客户端拒绝，预检失败不能提交', async () => {
    const { instance } = mount(SkillZipImportDialog);
    await instance.value.open();
    await settle();
    await selectFile(document.querySelector('input[type=file]')!, new File(['bad'], 'test.txt'));
    expect(request).not.toHaveBeenCalled();
    expect(document.body.textContent).toContain('请选择 .zip');
    expect(button('确认导入').disabled).toBe(true);
    vi.mocked(request).mockRejectedValueOnce(new Error('缺少 SKILL.md'));
    await selectFile(document.querySelector('input[type=file]')!, new File(['zip'], 'test.zip'));
    expect(document.body.textContent).toContain('缺少 SKILL.md');
    expect(button('确认导入').disabled).toBe(true);
  });
  it('无冲突技能默认作为新技能导入', async () => {
    const { instance } = mount(SkillZipImportDialog);
    await instance.value.open();
    await settle();
    vi.mocked(request).mockResolvedValueOnce({
      data: { ...inspection, existingSkillId: null, existingVersion: null, hasScripts: false }
    } as any);
    await selectFile(document.querySelector('input[type=file]')!, new File(['zip'], 'new.zip'));
    expect(document.body.textContent).not.toContain('覆盖升级已有技能');
    button('确认导入').click();
    await settle();
    const data = (vi.mocked(request).mock.calls.find(([config]) => config.url.endsWith('/package/import'))![0] as any)
      .data as FormData;
    expect(data.get('overwrite')).toBe('false');
    expect(data.get('scopeType')).toBe('PRIVATE');
    expect(data.get('status')).toBe('0');
  });
});

describe('Python 依赖管理对话框', () => {
  it.each([
    ['Python 3.13.3', 'Python 3.13.3'],
    ['3.12.4', 'Python 3.12.4'],
    ['pYtHoN 3.13.3', 'pYtHoN 3.13.3'],
    ['', 'Python —'],
    [undefined, 'Python —']
  ])('版本 %j 显示为 %s', async (pythonVersion, expected) => {
    vi.mocked(request).mockResolvedValueOnce({ data: { ...environment, pythonVersion } } as any);
    const { instance } = mount(PythonDepsDialog);
    await instance.value.open();
    await settle();
    expect(document.querySelector('.environment-bar strong')?.textContent?.trim()).toBe(expected);
  });
  it('预填依赖、显示环境、忽略注释、安装后展示 stdout/stderr 和退出码', async () => {
    const { instance } = mount(PythonDepsDialog);
    await instance.value.open('requests>=2.31.0\n# comment\n');
    await settle();
    expect((document.querySelector('textarea') as HTMLTextAreaElement).value).toContain('requests>=2.31.0');
    expect(document.body.textContent).toContain('/sandbox/venv');
    expect(document.body.textContent).toContain('https://mirror.example/simple');
    button('开始安装 (pip install)').click();
    await settle();
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({ url: '/multiAgent/skill/python/install', data: { specs: ['requests>=2.31.0'] } })
    );
    expect(document.querySelector('.pip-output')?.textContent).toContain('Successfully installed requests');
    expect(document.body.textContent).toContain('退出码 0');
  });
  it('无效依赖或超过 50 条时禁止安装，安装失败日志保持可见', async () => {
    const { instance } = mount(PythonDepsDialog);
    await instance.value.open('-r requirements.txt');
    await settle();
    expect(button('开始安装 (pip install)').disabled).toBe(true);
    expect(document.body.textContent).toContain('第 1 行格式无效');
    await inputValue(document.querySelector('textarea')!, Array.from({ length: 51 }, (_, i) => `pkg${i}`).join('\n'));
    expect(button('开始安装 (pip install)').disabled).toBe(true);
    await inputValue(document.querySelector('textarea')!, 'missing-package');
    vi.mocked(request).mockResolvedValueOnce({
      data: {
        ok: false,
        exitCode: 1,
        stdout: 'Looking in indexes',
        stderr: 'No matching distribution',
        packages: environment.packages
      }
    } as any);
    button('开始安装 (pip install)').click();
    await settle();
    expect(document.querySelector('.pip-output')?.textContent).toContain('No matching distribution');
    expect(document.body.textContent).toContain('退出码 1');
  });
  it('基础包不可卸载，普通包确认后卸载并刷新列表', async () => {
    const { instance } = mount(PythonDepsDialog);
    await instance.value.open();
    await settle();
    const uninstall = [...document.querySelectorAll<HTMLButtonElement>('.el-table button')].filter(
      item => item.textContent?.trim() === '卸载'
    );
    expect(uninstall).toHaveLength(4);
    expect(uninstall.slice(0, 3).every(item => item.disabled)).toBe(true);
    uninstall[0].click();
    await settle();
    expect(ElMessageBox.confirm).not.toHaveBeenCalled();
    uninstall[3].click();
    await settle();
    expect(ElMessageBox.confirm).toHaveBeenCalledOnce();
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({ url: '/multiAgent/skill/python/uninstall', data: { packages: ['requests'] } })
    );
    expect(vi.mocked(request).mock.calls.filter(([config]) => config.url.endsWith('/python/packages'))).toHaveLength(2);
  });
  it('包筛选、取消卸载及环境未就绪的保护', async () => {
    const { instance } = mount(PythonDepsDialog);
    await instance.value.open();
    await settle();
    await inputValue(document.querySelector('input[placeholder="筛选已安装包"]')!, 'requests');
    expect(document.querySelectorAll('.el-table__body tr')).toHaveLength(1);
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel');
    button('卸载').click();
    await settle();
    expect(vi.mocked(request).mock.calls.some(([config]) => config.url.endsWith('/python/uninstall'))).toBe(false);
    vi.mocked(request).mockResolvedValueOnce({ data: { ...environment, ready: false, indexUrl: null } } as any);
    button('刷新').click();
    await settle();
    expect(document.body.textContent).toContain('默认官方 PyPI');
    await inputValue(document.querySelector('textarea')!, 'requests');
    expect(button('开始安装 (pip install)').disabled).toBe(true);
  });
  it('安装过程中禁止重复提交及关闭，网络错误显示后可重试', async () => {
    const { instance } = mount(PythonDepsDialog);
    await instance.value.open('requests');
    await settle();
    let reject!: (reason: Error) => void;
    vi.mocked(request).mockImplementationOnce(
      () =>
        new Promise((_, no) => {
          reject = no;
        })
    );
    button('开始安装 (pip install)').click();
    await settle();
    expect(button('开始安装 (pip install)').disabled).toBe(true);
    expect(button('关闭').disabled).toBe(true);
    button('开始安装 (pip install)').click();
    await settle();
    expect(vi.mocked(request).mock.calls.filter(([config]) => config.url.endsWith('/python/install'))).toHaveLength(1);
    reject(new Error('连接超时'));
    await settle();
    expect(document.body.textContent).toContain('连接超时');
    expect(button('开始安装 (pip install)').disabled).toBe(false);
  });
});

describe('CodeMirror 与技能 IDE', () => {
  it('真实编辑器提供行号、Tab 缩进、搜索、编辑事件及 Mod+S 保存', async () => {
    const changed = vi.fn();
    const save = vi.fn();
    mount(CodeMirrorEditor, { modelValue: 'print(1)', path: 'main.py', 'onUpdate:modelValue': changed, onSave: save });
    await settle();
    const view = editor('main.py');
    expect(document.querySelector('.cm-lineNumbers')).toBeTruthy();
    view.dispatch({ changes: { from: 0, insert: '# test\n' } });
    expect(changed).toHaveBeenLastCalledWith('# test\nprint(1)');
    view.contentDOM.dispatchEvent(
      new KeyboardEvent('keydown', { key: 's', code: 'KeyS', ctrlKey: true, bubbles: true, cancelable: true })
    );
    expect(save).toHaveBeenCalledOnce();
    view.contentDOM.dispatchEvent(
      new KeyboardEvent('keydown', { key: 'f', code: 'KeyF', ctrlKey: true, bubbles: true, cancelable: true })
    );
    await settle();
    expect(document.querySelector('.cm-search')).toBeTruthy();
    view.contentDOM.dispatchEvent(
      new KeyboardEvent('keydown', { key: 'Tab', code: 'Tab', bubbles: true, cancelable: true })
    );
    expect(changed).toHaveBeenLastCalledWith(expect.stringContaining('  # test'));
  });
  it('渲染文件树、实际编辑文件并用最新哈希保存全部', async () => {
    const changed = vi.fn();
    const { instance } = mount(SkillIdeDialog, { onChanged: changed });
    await instance.value.open(skill);
    await settle();
    expect([...document.querySelectorAll('.file-name')].map(node => node.textContent)).toContain('main.py');
    editor('SKILL.md').dispatch({ changes: { from: 0, insert: '更新 ' } });
    await settle();
    expect(document.body.textContent).toContain('● SKILL.md');
    const python = [...document.querySelectorAll<HTMLElement>('.file-name')].find(
      node => node.textContent === 'main.py'
    )!;
    python.click();
    await settle();
    editor('scripts/main.py').dispatch({ changes: { from: 0, insert: '# changed\n' } });
    await settle();
    button('保存全部').click();
    await settle();
    const writes = vi
      .mocked(request)
      .mock.calls.filter(([config]) => config.method === 'put')
      .map(([config]) => (config as any).data);
    expect(writes).toEqual([
      { path: 'SKILL.md', content: '更新 # 技能', expectedSha256: 'hash-1' },
      { path: 'scripts/main.py', content: '# changed\nprint("hello")', expectedSha256: 'hash-2' }
    ]);
    expect(changed).toHaveBeenCalledTimes(2);
    expect(document.body.textContent).toContain('0 个未保存文件');
  });
  it('未保存标签关闭和整个弹窗关闭均支持取消', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    editor('SKILL.md').dispatch({ changes: { from: 0, insert: 'dirty' } });
    await settle();
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel');
    (document.querySelector('[aria-label="关闭 SKILL.md"]') as HTMLButtonElement).click();
    await settle();
    expect(document.querySelector('.cm-editor')).toBeTruthy();
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel');
    (document.querySelector('.el-dialog__headerbtn') as HTMLButtonElement).click();
    await settle();
    expect(ElMessageBox.confirm).toHaveBeenCalledTimes(2);
    expect(document.querySelector('.skill-ide-dialog')?.textContent).toContain('SKILL.md');
  });
  it('409 冲突不清除脏状态，接受重新加载后显示服务器版本', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    editor('SKILL.md').dispatch({ changes: { from: 0, insert: 'dirty' } });
    await settle();
    vi.mocked(request).mockRejectedValueOnce(new Error('技能包已被其他人修改，请刷新后重试'));
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel');
    button('保存当前文件 (⌘/Ctrl+S)').click();
    await settle();
    expect(document.body.textContent).toContain('● SKILL.md');
    expect(editor('SKILL.md').state.doc.toString()).toContain('dirty');
    vi.mocked(request).mockRejectedValueOnce({ response: { status: 409 }, message: 'conflict' });
    button('保存当前文件 (⌘/Ctrl+S)').click();
    await settle();
    expect(editor('SKILL.md').state.doc.toString()).toBe('# 技能');
    expect(document.body.textContent).toContain('0 个未保存文件');
  });
  it('新建文件与目录发送相对路径及哈希，根 SKILL.md 显示保护锁', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    const root = [...document.querySelectorAll('.file-node')].find(
      node => node.querySelector('.file-name')?.textContent === 'SKILL.md'
    )!;
    expect(root.querySelector('.node-actions')).toBeNull();
    expect(root.querySelectorAll('.el-icon')).toHaveLength(2);
    button('新建文件').click();
    await settle();
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({ method: 'put', data: { path: 'new.txt', content: '', expectedSha256: 'hash-1' } })
    );
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: 'new-folder', action: 'confirm' });
    button('新建文件夹').click();
    await settle();
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({
        url: `/multiAgent/skill/${id}/mkdir`,
        data: { path: 'new-folder', expectedSha256: 'hash-2' }
      })
    );
  });
  it('Markdown 预览清洗 HTML，requirements 以当前内容预填安装', async () => {
    const install = vi.fn();
    const { instance } = mount(SkillIdeDialog, { onInstallDeps: install });
    await instance.value.open(skill);
    await settle();
    const view = editor('SKILL.md');
    view.dispatch({
      changes: {
        from: 0,
        to: view.state.doc.length,
        insert: '# 标题\n<script>alert(1)</script>\n[危险](javascript:alert(1))\n<img src="x" onerror="alert(1)">'
      }
    });
    await settle();
    (document.querySelector('.el-switch') as HTMLElement).click();
    await settle();
    const preview = document.querySelector('.markdown-preview')!;
    expect(preview.querySelector('h1')?.textContent).toBe('标题');
    expect(preview.querySelector('script')).toBeNull();
    expect(preview.innerHTML).not.toContain('onerror');
    expect(preview.innerHTML).not.toContain('javascript:');
    [...document.querySelectorAll<HTMLElement>('.file-name')]
      .find(node => node.textContent === 'requirements.txt')!
      .click();
    await settle();
    editor('requirements.txt').dispatch({
      changes: { from: 0, to: editor('requirements.txt').state.doc.length, insert: 'pandas==2.2.0' }
    });
    await settle();
    button('一键安装这些依赖到沙箱').click();
    expect(install).toHaveBeenLastCalledWith('pandas==2.2.0');
  });
  it('图片和二进制使用只读视图，导出 ZIP 调用下载工具', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    [...document.querySelectorAll<HTMLElement>('.file-name')].find(node => node.textContent === 'chart.png')!.click();
    await settle();
    expect(document.querySelector<HTMLImageElement>('.binary-preview img')?.src).toBe('data:image/png;base64,aGVsbG8=');
    [...document.querySelectorAll<HTMLElement>('.file-name')].find(node => node.textContent === 'data.bin')!.click();
    await settle();
    expect(document.body.textContent).toContain('此文件为只读二进制文件');
    expect(button('保存当前文件 (⌘/Ctrl+S)').disabled).toBe(true);
    button('导出 ZIP').click();
    await settle();
    const { saveBlob } = await import('@/utils/save');
    expect(saveBlob).toHaveBeenCalledWith(expect.any(Blob), 'test-skill-2.0.0.zip');
  });
  it('目录上下文支持重命名和递归删除并携带最新哈希', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    const folder = [...document.querySelectorAll('.file-node')].find(
      node => node.querySelector('.file-name')?.textContent === 'scripts'
    )!;
    vi.mocked(ElMessageBox.prompt).mockResolvedValueOnce({ value: 'tools', action: 'confirm' });
    const trigger = folder.querySelector('.node-actions') as HTMLButtonElement;
    trigger.click();
    await settle();
    const menu = document.getElementById(trigger.getAttribute('aria-controls')!)!;
    expect(menu).toBeTruthy();
    const rename = [...menu.querySelectorAll<HTMLElement>('.el-dropdown-menu__item')].find(
      node => node.textContent?.trim() === '重命名'
    )!;
    rename.click();
    await settle();
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({
        url: `/multiAgent/skill/${id}/file/rename`,
        data: { fromPath: 'scripts', toPath: 'tools', expectedSha256: 'hash-1' }
      })
    );
    (folder.querySelector('.node-actions') as HTMLButtonElement).click();
    await settle();
    const remove = [...menu.querySelectorAll<HTMLElement>('.el-dropdown-menu__item')].find(
      node => node.textContent?.trim() === '删除'
    )!;
    remove.click();
    await settle();
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({ method: 'delete', params: { path: 'scripts', expectedSha256: 'hash-2' } })
    );
    expect(ElMessageBox.confirm).toHaveBeenCalledWith(
      expect.stringContaining('及其全部文件'),
      '删除文件',
      expect.anything()
    );
  });
  it('上传到所选目录并在覆盖前确认，取消整包替换保留编辑', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    [...document.querySelectorAll<HTMLElement>('.file-name')].find(node => node.textContent === 'scripts')!.click();
    await settle();
    await selectFile(document.querySelector('[aria-label="上传技能文件"]')!, new File(['new'], 'helper.py'));
    const upload = vi.mocked(request).mock.calls.find(([config]) => config.url.endsWith('/file/upload'))![0] as any;
    expect(upload.data.get('dirPath')).toBe('scripts');
    expect(upload.data.get('expectedSha256')).toBe('hash-1');
    expect(document.querySelector('[aria-label="编辑 scripts/helper.py"]')).toBeTruthy();
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel');
    await selectFile(document.querySelector('[aria-label="上传技能文件"]')!, new File(['replace'], 'main.py'));
    expect(vi.mocked(request).mock.calls.filter(([config]) => config.url.endsWith('/file/upload'))).toHaveLength(1);
    editor('scripts/helper.py').dispatch({ changes: { from: 0, insert: 'dirty' } });
    await settle();
    vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce('cancel');
    await selectFile(document.querySelector('[aria-label="替换技能 ZIP"]')!, new File(['zip'], 'new.zip'));
    expect(vi.mocked(request).mock.calls.some(([config]) => config.url.endsWith('/package/replace'))).toBe(false);
    expect(document.body.textContent).toContain('● scripts/helper.py');
    await selectFile(document.querySelector('[aria-label="替换技能 ZIP"]')!, new File(['zip'], 'new.zip'));
    expect(request).toHaveBeenCalledWith(
      expect.objectContaining({
        url: `/multiAgent/skill/${id}/package/replace`,
        method: 'post',
        data: expect.any(FormData)
      })
    );
    expect(document.body.textContent).toContain('0 个未保存文件');
    expect(editor('SKILL.md')).toBeTruthy();
  });
  it('切换图片后保留文本编辑器的撤销历史', async () => {
    const { instance } = mount(SkillIdeDialog);
    await instance.value.open(skill);
    await settle();
    const original = editor('SKILL.md');
    original.dispatch({ changes: { from: 0, insert: 'dirty' } });
    await settle();
    [...document.querySelectorAll<HTMLElement>('.file-name')].find(node => node.textContent === 'chart.png')!.click();
    await settle();
    [...document.querySelectorAll<HTMLElement>('[role=tab]')]
      .find(node => node.textContent?.includes('SKILL.md'))!
      .click();
    await settle();
    expect(editor('SKILL.md')).toBe(original);
    original.contentDOM.dispatchEvent(
      new KeyboardEvent('keydown', { key: 'z', code: 'KeyZ', ctrlKey: true, bubbles: true, cancelable: true })
    );
    await settle();
    expect(original.state.doc.toString()).toBe('# 技能');
  });
  it('一键安装合并所有 requirements 文件，使用未保存的新内容', async () => {
    const install = vi.fn();
    const { instance } = mount(SkillIdeDialog, { onInstallDeps: install });
    vi.mocked(request).mockResolvedValueOnce({
      data: { ...fileTree, files: [...fileTree.files, entry('scripts/requirements.txt')] }
    } as any);
    await instance.value.open(skill);
    await settle();
    [...document.querySelectorAll<HTMLElement>('.file-name')]
      .find(node => node.textContent === 'requirements.txt')!
      .click();
    await settle();
    const view = editor('scripts/requirements.txt');
    view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: 'pandas==2.2' } });
    await settle();
    button('一键安装本技能依赖').click();
    await settle();
    expect(install).toHaveBeenCalledWith('requests>=2.31.0\n# comment\npandas==2.2');
  });
});
