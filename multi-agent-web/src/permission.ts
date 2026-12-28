import { to as tos } from 'await-to-js';
import { ElMessage } from 'element-plus/es';
import * as NProgressModule from 'nprogress';
import 'nprogress/nprogress.css';
import { usePermissionStore } from '@/store/modules/permission';
import { useSettingsStore } from '@/store/modules/settings';
import { useUserStore } from '@/store/modules/user';
import { getToken } from '@/utils/auth';
import { isHandledRequestError, isRelogin } from '@/utils/request';
import { isHttp, isPathMatch } from '@/utils/validate';
import { canAccessManagement } from '@/views/multiAgent/workspace/presentation';
import router from './router';

const NProgress = ('default' in NProgressModule ? NProgressModule.default : NProgressModule) as typeof NProgressModule;

NProgress.configure({ showSpinner: false });
const whiteList = ['/login', '/register', '/social-callback', '/register*', '/register/*'];

const isWhiteList = (path: string) => {
  return whiteList.some(pattern => isPathMatch(pattern, path));
};

const isWorkspacePath = (path: string) => {
  return ['/workspace', '/401', '/404'].includes(path) || path.startsWith('/share/') || isWhiteList(path);
};

router.beforeEach(async (to, from) => {
  NProgress.start();
  if (getToken()) {
    to.meta.title && useSettingsStore().setTitle(to.meta.title as string);
    const userStore = useUserStore();
    const permissionStore = usePermissionStore();
    let routesLoaded = false;
    // 登录页也必须先加载角色与菜单，避免普通用户被直接送进后台首页。
    if (userStore.roles.length === 0 && (to.path === '/login' || !isWhiteList(to.path))) {
      isRelogin.show = true;
      const [err] = await tos(userStore.getInfo());
      isRelogin.show = false;
      if (err) {
        await userStore.logout();
        if (!isHandledRequestError(err)) {
          ElMessage.error(err instanceof Error ? err.message : String(err));
        }
        return { path: '/' };
      }
      const accessRoutes = await permissionStore.generateRoutes();
      accessRoutes.forEach(route => {
        if (!isHttp(route.path)) {
          router.addRoute(route);
        }
      });
      routesLoaded = true;
    }
    const canManage = canAccessManagement(userStore.roles, userStore.permissions, permissionStore.topbarRouters);
    if (to.path === '/login') {
      NProgress.done();
      return { path: canManage ? '/' : '/workspace' };
    }
    if (!canManage && !isWorkspacePath(to.path)) {
      return { path: '/workspace', replace: true };
    }
    if (routesLoaded) {
      // 重新匹配刚添加的动态路由。
      return {
        path: to.path,
        replace: true,
        params: to.params,
        query: to.query,
        hash: to.hash,
        name: to.name as string
      };
    }
    return true;
  } else {
    // 没有token
    if (isWhiteList(to.path)) {
      // 在免登录白名单，直接进入
      return true;
    } else {
      const redirect = encodeURIComponent(to.fullPath || '/');
      NProgress.done();
      return `/login?redirect=${redirect}`; // 否则全部重定向到登录页
    }
  }
});

router.afterEach(() => {
  NProgress.done();
});
