-- ============================================================================
-- MaoMaoAgent Multi-Agent Workbench 全量初始化 SQL (MySQL 8.0+)
-- 包含基础 RBAC 底座与多 Agent 全部业务表、菜单、默认配置（均已脱敏并指向 127.0.0.1）
-- ============================================================================
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- >>> BEGIN ry_vue.sql
-- ----------------------------
-- 第三方平台授权表
-- ----------------------------
create table sys_social
(
    id                 bigint           not null        comment '主键',
    user_id            bigint           not null        comment '用户ID',
    auth_id            varchar(255)     not null        comment '平台+平台唯一id',
    source             varchar(255)     not null        comment '用户来源',
    open_id            varchar(255)     default null    comment '平台编号唯一id',
    user_name          varchar(30)      not null        comment '登录账号',
    nick_name          varchar(30)      default ''      comment '用户昵称',
    email              varchar(255)     default ''      comment '用户邮箱',
    avatar             varchar(500)     default ''      comment '头像地址',
    access_token       varchar(2000)     not null       comment '用户的授权令牌',
    expire_in          int              default null    comment '用户的授权令牌的有效期，部分平台可能没有',
    refresh_token      varchar(2000)     default null    comment '刷新令牌，部分平台可能没有',
    access_code        varchar(255)     default null    comment '平台的授权信息，部分平台可能没有',
    union_id           varchar(255)     default null    comment '用户的 unionid',
    scope              varchar(255)     default null    comment '授予的权限，部分平台可能没有',
    token_type         varchar(255)     default null    comment '个别平台的授权信息，部分平台可能没有',
    id_token           varchar(2000)    default null    comment 'id token，部分平台可能没有',
    mac_algorithm      varchar(255)     default null    comment '小米平台用户的附带属性，部分平台可能没有',
    mac_key            varchar(255)     default null    comment '小米平台用户的附带属性，部分平台可能没有',
    code               varchar(255)     default null    comment '用户的授权code，部分平台可能没有',
    oauth_token        varchar(255)     default null    comment 'Twitter平台用户的附带属性，部分平台可能没有',
    oauth_token_secret varchar(255)     default null    comment 'Twitter平台用户的附带属性，部分平台可能没有',
    create_dept        bigint(20)                       comment '创建部门',
    create_by          bigint(20)                       comment '创建者',
    create_time        datetime                         comment '创建时间',
    update_by          bigint(20)                       comment '更新者',
    update_time        datetime                         comment '更新时间',
    del_flag           char(1)          default '0'     comment '删除标志（0代表存在 1代表删除）',
    PRIMARY KEY (id)
) engine=innodb comment = '社会化关系表';

-- ----------------------------
-- 1、部门表
-- ----------------------------
create table sys_dept (
    dept_id           bigint(20)      not null                   comment '部门id',
    parent_id         bigint(20)      default 0                  comment '父部门id',
    ancestors         varchar(500)    default ''                 comment '祖级列表',
    dept_name         varchar(30)     default ''                 comment '部门名称',
    dept_category     varchar(100)    default null               comment '部门类别编码',
    order_num         int(4)          default 0                  comment '显示顺序',
    leader            bigint(20)      default null               comment '负责人',
    phone             varchar(11)     default null               comment '联系电话',
    email             varchar(50)     default null               comment '邮箱',
    status            char(1)         default '0'                comment '部门状态（0正常 1停用）',
    del_flag          char(1)         default '0'                comment '删除标志（0代表存在 1代表删除）',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    primary key (dept_id),
    key idx_sys_dept_parent_id (parent_id)
) engine=innodb comment = '部门表';

-- ----------------------------
-- 初始化-部门表数据
-- ----------------------------


insert into sys_dept values(1761000000000000100, 0, '0', 'XXX科技', null, 0, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000101, 1761000000000000100, '0,1761000000000000100', '深圳总公司', null, 1, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000102, 1761000000000000100, '0,1761000000000000100', '长沙分公司', null, 2, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000103, 1761000000000000101, '0,1761000000000000100,1761000000000000101', '研发部门', null, 1, 1761100000000000001, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000104, 1761000000000000101, '0,1761000000000000100,1761000000000000101', '市场部门', null, 2, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000105, 1761000000000000101, '0,1761000000000000100,1761000000000000101', '测试部门', null, 3, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000106, 1761000000000000101, '0,1761000000000000100,1761000000000000101', '财务部门', null, 4, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000107, 1761000000000000101, '0,1761000000000000100,1761000000000000101', '运维部门', null, 5, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000108, 1761000000000000102, '0,1761000000000000100,1761000000000000102', '市场部门', null, 1, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);
insert into sys_dept values(1761000000000000109, 1761000000000000102, '0,1761000000000000100,1761000000000000102', '财务部门', null, 2, null, '15888888888', 'xxx@qq.com', '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null);


-- ----------------------------
-- 2、用户信息表
-- ----------------------------
create table sys_user (
    user_id           bigint(20)      not null                   comment '用户ID',
    dept_id           bigint(20)      default null               comment '部门ID',
    user_name         varchar(30)     not null                   comment '用户账号',
    nick_name         varchar(30)     not null                   comment '用户昵称',
    user_type         varchar(10)     default 'sys_user'         comment '用户类型（sys_user系统用户）',
    email             varchar(50)     default ''                 comment '用户邮箱',
    phone_number      varchar(11)     default ''                 comment '手机号码',
    gender            char(1)         default '0'                comment '用户性别（0男 1女 2未知）',
    avatar            bigint(20)                                 comment '头像地址',
    password          varchar(100)    default ''                 comment '密码',
    status            char(1)         default '0'                comment '账号状态（0正常 1停用）',
    del_flag          char(1)         default '0'                comment '删除标志（0代表存在 1代表删除）',
    login_ip          varchar(128)    default ''                 comment '最后登录IP',
    login_date        datetime                                   comment '最后登录时间',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    remark            varchar(500)    default null               comment '备注',
    primary key (user_id),
    key idx_sys_user_dept_id   (dept_id),
    key idx_sys_user_create_by (create_by),
    key idx_sys_user_user_name (user_name),
    key idx_sys_user_phone     (phone_number)
) engine=innodb comment = '用户信息表';

-- ----------------------------
-- 初始化-用户信息表数据
-- ----------------------------
insert into sys_user values(1761100000000000001, 1761000000000000103, 'admin', '超级管理员', 'sys_user', 'admin@example.com', '15888888888', '1', null, '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', '0', '0', '127.0.0.1', sysdate(), 1761000000000000103, 1761100000000000001, sysdate(), null, null, '管理员');
insert into sys_user values(1761100000000000003, 1761000000000000108, 'test', '本部门及以下 密码666666', 'sys_user', '', '', '0', null, '$2a$10$b8yUzN0C71sbz.PhNOCgJe.Tu1yWC3RNrTyjSQ8p1W0.aaUXUJ.Ne', '0', '0', '127.0.0.1', sysdate(), 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000003, sysdate(), null);
insert into sys_user values(1761100000000000004, 1761000000000000102, 'test1', '仅本人 密码666666', 'sys_user', '', '', '0', null, '$2a$10$b8yUzN0C71sbz.PhNOCgJe.Tu1yWC3RNrTyjSQ8p1W0.aaUXUJ.Ne', '0', '0', '127.0.0.1', sysdate(), 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000004, sysdate(), null);

-- ----------------------------
-- 3、岗位信息表
-- ----------------------------
create table sys_post
(
    post_id       bigint(20)      not null                   comment '岗位ID',
    dept_id       bigint(20)      not null                   comment '部门id',
    post_code     varchar(64)     not null                   comment '岗位编码',
    post_category varchar(100)    default null               comment '岗位类别编码',
    post_name     varchar(50)     not null                   comment '岗位名称',
    post_sort     int(4)          not null                   comment '显示顺序',
    status        char(1)         not null                   comment '状态（0正常 1停用）',
    del_flag      char(1)         default '0'                comment '删除标志（0代表存在 1代表删除）',
    create_dept   bigint(20)      default null               comment '创建部门',
    create_by     bigint(20)      default null               comment '创建者',
    create_time   datetime                                   comment '创建时间',
    update_by     bigint(20)      default null               comment '更新者',
    update_time   datetime                                   comment '更新时间',
    remark        varchar(500)    default null               comment '备注',
    primary key (post_id),
    key idx_sys_post_dept_id (dept_id)
) engine=innodb comment = '岗位信息表';

-- ----------------------------
-- 初始化-岗位信息表数据
-- ----------------------------
insert into sys_post values(1761200000000000001, 1761000000000000103, 'ceo', null, '董事长', 1, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_post values(1761200000000000002, 1761000000000000100, 'se', null, '项目经理', 2, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_post values(1761200000000000003, 1761000000000000100, 'hr', null, '人力资源', 3, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_post values(1761200000000000004, 1761000000000000100, 'user', null, '普通员工', 4, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');


-- ----------------------------
-- 4、角色信息表
-- ----------------------------
create table sys_role (
    role_id              bigint(20)      not null                   comment '角色ID',
    role_name            varchar(30)     not null                   comment '角色名称',
    role_key             varchar(100)    not null                   comment '角色权限字符串',
    role_sort            int(4)          not null                   comment '显示顺序',
    data_scope           char(1)         default '1'                comment '数据范围（1：全部数据权限 2：自定数据权限 3：本部门数据权限 4：本部门及以下数据权限 5：仅本人数据权限 6：部门及以下或本人数据权限）',
    menu_check_strictly  tinyint(1)      default 1                  comment '菜单树选择项是否关联显示',
    dept_check_strictly  tinyint(1)      default 1                  comment '部门树选择项是否关联显示',
    status               char(1)         not null                   comment '角色状态（0正常 1停用）',
    del_flag             char(1)         default '0'                comment '删除标志（0代表存在 1代表删除）',
    create_dept          bigint(20)      default null               comment '创建部门',
    create_by            bigint(20)      default null               comment '创建者',
    create_time          datetime                                   comment '创建时间',
    update_by            bigint(20)      default null               comment '更新者',
    update_time          datetime                                   comment '更新时间',
    remark               varchar(500)    default null               comment '备注',
    primary key (role_id),
    key idx_sys_role_create_dept (create_dept),
    key idx_sys_role_create_by   (create_by)
) engine=innodb comment = '角色信息表';

-- ----------------------------
-- 初始化-角色信息表数据
-- ----------------------------
insert into sys_role values(1761300000000000001, '超级管理员', 'superadmin', 1, 1, 1, 1, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '超级管理员');
insert into sys_role values(1761300000000000003, '本部门及以下', 'test1', 3, 4, 1, 1, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_role values(1761300000000000004, '仅本人', 'test2', 4, 5, 1, 1, '0', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');

-- ----------------------------
-- 5、菜单权限表
-- ----------------------------
create table sys_menu (
    menu_id           bigint(20)      not null                   comment '菜单ID',
    menu_name         varchar(50)     not null                   comment '菜单名称',
    parent_id         bigint(20)      default 0                  comment '父菜单ID',
    order_num         int(4)          default 0                  comment '显示顺序',
    path              varchar(200)    default ''                 comment '路由地址',
    component         varchar(255)    default null               comment '组件路径',
    query_param       varchar(255)    default null               comment '路由参数',
    is_frame          char(1)         default 'N'                comment '是否为外链（Y是 N否）',
    is_cache          char(1)         default 'Y'                comment '是否缓存（Y缓存 N不缓存）',
    menu_type         char(1)         default ''                 comment '菜单类型（M目录 C菜单 F按钮）',
    visible           char(1)         default 0                  comment '显示状态（0显示 1隐藏）',
    status            char(1)         default 0                  comment '菜单状态（0正常 1停用）',
    perms             varchar(100)    default null               comment '权限标识',
    icon              varchar(100)    default '#'                comment '菜单图标',
    active_menu       varchar(255)    default ''                 comment '激活菜单路径',
    ext               varchar(2000)   default ''                 comment '扩展字段',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    remark            varchar(500)    default ''                 comment '备注',
    primary key (menu_id)
) engine=innodb comment = '菜单权限表';

-- ----------------------------
-- 初始化-菜单信息表数据
-- ----------------------------
-- 一级菜单
insert into sys_menu values(1761400000000000001, '系统管理', 0, 1, 'system', null, '', 'N', 'Y', 'M', '0', '0', '', 'system', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '系统管理目录');
insert into sys_menu values(1761400000000000002, '系统监控', 0, 2, 'monitor', null, '', 'N', 'Y', 'M', '0', '0', '', 'monitor', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '系统监控目录');
-- 二级菜单
insert into sys_menu values(1761400000000000100, '用户管理', 1761400000000000001, 1, 'user', 'system/user/index', '', 'N', 'Y', 'C', '0', '0', 'system:user:list', 'user', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '用户管理菜单');
insert into sys_menu values(1761400000000000101, '角色管理', 1761400000000000001, 2, 'role', 'system/role/index', '', 'N', 'Y', 'C', '0', '0', 'system:role:list', 'peoples', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '角色管理菜单');
insert into sys_menu values(1761400000000000102, '菜单管理', 1761400000000000001, 3, 'menu', 'system/menu/index', '', 'N', 'Y', 'C', '0', '0', 'system:menu:list', 'tree-table', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '菜单管理菜单');
insert into sys_menu values(1761400000000000103, '部门管理', 1761400000000000001, 4, 'dept', 'system/dept/index', '', 'N', 'Y', 'C', '0', '0', 'system:dept:list', 'tree', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '部门管理菜单');
insert into sys_menu values(1761400000000000104, '岗位管理', 1761400000000000001, 5, 'post', 'system/post/index', '', 'N', 'Y', 'C', '0', '0', 'system:post:list', 'post', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '岗位管理菜单');
insert into sys_menu values(1761400000000000105, '字典管理', 1761400000000000001, 6, 'dict', 'system/dict/index', '', 'N', 'Y', 'C', '0', '0', 'system:dict:list', 'dict', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '字典管理菜单');
insert into sys_menu values(1761400000000000106, '参数设置', 1761400000000000001, 7, 'config', 'system/config/index', '', 'N', 'Y', 'C', '0', '0', 'system:config:list', 'edit', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '参数设置菜单');
insert into sys_menu values(1761400000000000140, '品牌与外观', 1761400000000000001, 8, 'branding', 'system/branding/index', '', 'N', 'Y', 'C', '0', '0', 'system:branding:list', 'theme', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '一键修改系统Logo与项目名称');
insert into sys_menu values(1761400000000000107, '通知公告', 1761400000000000001, 9, 'notice', 'system/notice/index', '', 'N', 'Y', 'C', '0', '0', 'system:notice:list', 'message', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '通知公告菜单');
insert into sys_menu values(1761400000000000108, '日志管理', 1761400000000000001, 10, 'log', '', '', 'N', 'Y', 'M', '0', '0', '', 'log', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '日志管理菜单');
insert into sys_menu values(1761400000000000109, '在线用户', 1761400000000000002, 1, 'online', 'monitor/online/index', '', 'N', 'Y', 'C', '0', '0', 'monitor:online:list', 'online', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '在线用户菜单');
insert into sys_menu values(1761400000000000113, '缓存监控', 1761400000000000002, 5, 'cache', 'monitor/cache/index', '', 'N', 'Y', 'C', '0', '0', 'monitor:cache:list', 'redis', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '缓存监控菜单');
insert into sys_menu values(1761400000000000123, '客户端管理', 1761400000000000001, 11, 'client', 'system/client/index', '', 'N', 'Y', 'C', '0', '0', 'system:client:list', 'international', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '客户端管理菜单');
insert into sys_menu values(1761400000000000130, '分配用户', 1761400000000000001, 2, 'role-auth/user/:roleId', 'system/role/authUser', '', 'N', 'N', 'C', '1', '0', 'system:role:edit', '#', '/system/role', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000000131, '分配角色', 1761400000000000001, 1, 'user-auth/role/:userId', 'system/user/authRole', '', 'N', 'N', 'C', '1', '0', 'system:user:edit', '#', '/system/user', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000000133, '文件配置管理', 1761400000000000001, 10, 'oss-config/index', 'system/oss/config', '', 'N', 'N', 'C', '1', '0', 'system:ossConfig:list', '#', '/system/oss', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');

-- springboot-admin监控
insert into sys_menu values(1761400000000000117, 'Admin监控', 1761400000000000002, 5, 'Admin', 'monitor/admin/index', '', 'N', 'Y', 'C', '0', '0', 'monitor:admin:list', 'dashboard', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, 'Admin监控菜单');
-- oss菜单
insert into sys_menu values(1761400000000000118, '文件管理', 1761400000000000001, 10, 'oss', 'system/oss/index', '', 'N', 'Y', 'C', '0', '0', 'system:oss:list', 'upload', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '文件管理菜单');
-- snail-job server控制台
insert into sys_menu values(1761400000000000120, '任务调度中心', 1761400000000000002, 6, 'snailjob', 'monitor/snailjob/index', '', 'N', 'Y', 'C', '0', '0', 'monitor:snailjob:list', 'job', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, 'SnailJob控制台菜单');

-- 三级菜单
insert into sys_menu values(1761400000000000500, '操作日志', 1761400000000000108, 1, 'operlog', 'monitor/operlog/index', '', 'N', 'Y', 'C', '0', '0', 'monitor:operlog:list', 'form', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '操作日志菜单');
insert into sys_menu values(1761400000000000501, '登录日志', 1761400000000000108, 2, 'logininfo', 'monitor/logininfo/index', '', 'N', 'Y', 'C', '0', '0', 'monitor:logininfo:list', 'logininfo', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '登录日志菜单');
-- 用户管理按钮
insert into sys_menu values(1761400000000001001, '用户查询', 1761400000000000100, 1, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001002, '用户新增', 1761400000000000100, 2, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001003, '用户修改', 1761400000000000100, 3, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001004, '用户删除', 1761400000000000100, 4, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001005, '用户导出', 1761400000000000100, 5, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001006, '用户导入', 1761400000000000100, 6, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:import', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001007, '重置密码', 1761400000000000100, 7, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:user:resetPwd', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 角色管理按钮
insert into sys_menu values(1761400000000001008, '角色查询', 1761400000000000101, 1, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:role:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001009, '角色新增', 1761400000000000101, 2, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:role:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001010, '角色修改', 1761400000000000101, 3, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:role:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001011, '角色删除', 1761400000000000101, 4, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:role:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001012, '角色导出', 1761400000000000101, 5, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:role:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 菜单管理按钮
insert into sys_menu values(1761400000000001013, '菜单查询', 1761400000000000102, 1, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:menu:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001014, '菜单新增', 1761400000000000102, 2, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:menu:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001015, '菜单修改', 1761400000000000102, 3, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:menu:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001016, '菜单删除', 1761400000000000102, 4, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:menu:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 部门管理按钮
insert into sys_menu values(1761400000000001017, '部门查询', 1761400000000000103, 1, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:dept:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001018, '部门新增', 1761400000000000103, 2, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:dept:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001019, '部门修改', 1761400000000000103, 3, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:dept:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001020, '部门删除', 1761400000000000103, 4, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:dept:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 岗位管理按钮
insert into sys_menu values(1761400000000001021, '岗位查询', 1761400000000000104, 1, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:post:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001022, '岗位新增', 1761400000000000104, 2, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:post:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001023, '岗位修改', 1761400000000000104, 3, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:post:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001024, '岗位删除', 1761400000000000104, 4, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:post:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001025, '岗位导出', 1761400000000000104, 5, '', '', '', 'N', 'Y', 'F', '0', '0', 'system:post:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 字典管理按钮
insert into sys_menu values(1761400000000001026, '字典查询', 1761400000000000105, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:dict:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001027, '字典新增', 1761400000000000105, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:dict:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001028, '字典修改', 1761400000000000105, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:dict:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001029, '字典删除', 1761400000000000105, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:dict:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001030, '字典导出', 1761400000000000105, 5, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:dict:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 参数设置按钮
insert into sys_menu values(1761400000000001031, '参数查询', 1761400000000000106, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:config:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001032, '参数新增', 1761400000000000106, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:config:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001033, '参数修改', 1761400000000000106, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:config:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001034, '参数删除', 1761400000000000106, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:config:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001035, '参数导出', 1761400000000000106, 5, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:config:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 通知公告按钮
insert into sys_menu values(1761400000000001036, '公告查询', 1761400000000000107, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:notice:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001037, '公告新增', 1761400000000000107, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:notice:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001038, '公告修改', 1761400000000000107, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:notice:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001039, '公告删除', 1761400000000000107, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:notice:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 操作日志按钮
insert into sys_menu values(1761400000000001040, '操作查询', 1761400000000000500, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:operlog:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001041, '操作删除', 1761400000000000500, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:operlog:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001042, '日志导出', 1761400000000000500, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:operlog:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 登录日志按钮
insert into sys_menu values(1761400000000001043, '登录查询', 1761400000000000501, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:logininfo:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001044, '登录删除', 1761400000000000501, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:logininfo:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001045, '日志导出', 1761400000000000501, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:logininfo:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001050, '账户解锁', 1761400000000000501, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:logininfo:unlock', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 在线用户按钮
insert into sys_menu values(1761400000000001046, '在线查询', 1761400000000000109, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:online:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001047, '批量强退', 1761400000000000109, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:online:batchLogout', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001048, '单条强退', 1761400000000000109, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'monitor:online:forceLogout', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- oss相关按钮
insert into sys_menu values(1761400000000001600, '文件查询', 1761400000000000118, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:oss:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001601, '文件上传', 1761400000000000118, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:oss:upload', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001602, '文件下载', 1761400000000000118, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:oss:download', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001603, '文件删除', 1761400000000000118, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:oss:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001620, '配置列表', 1761400000000000118, 5, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:ossConfig:list', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001621, '配置添加', 1761400000000000118, 6, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:ossConfig:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001622, '配置编辑', 1761400000000000118, 6, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:ossConfig:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001623, '配置删除', 1761400000000000118, 6, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:ossConfig:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');

-- 客户端管理按钮
insert into sys_menu values(1761400000000001061, '客户端管理查询', 1761400000000000123, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:client:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001062, '客户端管理新增', 1761400000000000123, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:client:add', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001063, '客户端管理修改', 1761400000000000123, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:client:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001064, '客户端管理删除', 1761400000000000123, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:client:remove', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001065, '客户端管理导出', 1761400000000000123, 5, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:client:export', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- 品牌与外观按钮
insert into sys_menu values(1761400000000001070, '品牌配置查询', 1761400000000000140, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:branding:query', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
insert into sys_menu values(1761400000000001071, '品牌配置修改', 1761400000000000140, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'system:branding:edit', '#', '', '', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '');
-- ----------------------------
-- 6、用户和角色关联表  用户N-1角色
-- ----------------------------
create table sys_user_role (
    user_id   bigint(20) not null comment '用户ID',
    role_id   bigint(20) not null comment '角色ID',
    primary key(user_id, role_id),
    key idx_sys_user_role_rid (role_id)
) engine=innodb comment = '用户和角色关联表';

-- ----------------------------
-- 初始化-用户和角色关联表数据
-- ----------------------------
insert into sys_user_role values (1761100000000000001, 1761300000000000001);
insert into sys_user_role values (1761100000000000003, 1761300000000000003);
insert into sys_user_role values (1761100000000000004, 1761300000000000004);

-- ----------------------------
-- 7、角色和菜单关联表  角色1-N菜单
-- ----------------------------
create table sys_role_menu (
    role_id   bigint(20) not null comment '角色ID',
    menu_id   bigint(20) not null comment '菜单ID',
    primary key(role_id, menu_id)
) engine=innodb comment = '角色和菜单关联表';

-- ----------------------------
-- 初始化-角色和菜单关联表数据
-- ----------------------------
insert into sys_role_menu values (1761300000000000003, 1761400000000000001);
insert into sys_role_menu values (1761300000000000003, 1761400000000000100);
insert into sys_role_menu values (1761300000000000003, 1761400000000000101);
insert into sys_role_menu values (1761300000000000003, 1761400000000000102);
insert into sys_role_menu values (1761300000000000003, 1761400000000000103);
insert into sys_role_menu values (1761300000000000003, 1761400000000000104);
insert into sys_role_menu values (1761300000000000003, 1761400000000000105);
insert into sys_role_menu values (1761300000000000003, 1761400000000000106);
insert into sys_role_menu values (1761300000000000003, 1761400000000000107);
insert into sys_role_menu values (1761300000000000003, 1761400000000000108);
insert into sys_role_menu values (1761300000000000003, 1761400000000000118);
insert into sys_role_menu values (1761300000000000003, 1761400000000000123);
insert into sys_role_menu values (1761300000000000003, 1761400000000000130);
insert into sys_role_menu values (1761300000000000003, 1761400000000000131);
insert into sys_role_menu values (1761300000000000003, 1761400000000000133);
insert into sys_role_menu values (1761300000000000003, 1761400000000000500);
insert into sys_role_menu values (1761300000000000003, 1761400000000000501);
insert into sys_role_menu values (1761300000000000003, 1761400000000001001);
insert into sys_role_menu values (1761300000000000003, 1761400000000001002);
insert into sys_role_menu values (1761300000000000003, 1761400000000001003);
insert into sys_role_menu values (1761300000000000003, 1761400000000001004);
insert into sys_role_menu values (1761300000000000003, 1761400000000001005);
insert into sys_role_menu values (1761300000000000003, 1761400000000001006);
insert into sys_role_menu values (1761300000000000003, 1761400000000001007);
insert into sys_role_menu values (1761300000000000003, 1761400000000001008);
insert into sys_role_menu values (1761300000000000003, 1761400000000001009);
insert into sys_role_menu values (1761300000000000003, 1761400000000001010);
insert into sys_role_menu values (1761300000000000003, 1761400000000001011);
insert into sys_role_menu values (1761300000000000003, 1761400000000001012);
insert into sys_role_menu values (1761300000000000003, 1761400000000001013);
insert into sys_role_menu values (1761300000000000003, 1761400000000001014);
insert into sys_role_menu values (1761300000000000003, 1761400000000001015);
insert into sys_role_menu values (1761300000000000003, 1761400000000001016);
insert into sys_role_menu values (1761300000000000003, 1761400000000001017);
insert into sys_role_menu values (1761300000000000003, 1761400000000001018);
insert into sys_role_menu values (1761300000000000003, 1761400000000001019);
insert into sys_role_menu values (1761300000000000003, 1761400000000001020);
insert into sys_role_menu values (1761300000000000003, 1761400000000001021);
insert into sys_role_menu values (1761300000000000003, 1761400000000001022);
insert into sys_role_menu values (1761300000000000003, 1761400000000001023);
insert into sys_role_menu values (1761300000000000003, 1761400000000001024);
insert into sys_role_menu values (1761300000000000003, 1761400000000001025);
insert into sys_role_menu values (1761300000000000003, 1761400000000001026);
insert into sys_role_menu values (1761300000000000003, 1761400000000001027);
insert into sys_role_menu values (1761300000000000003, 1761400000000001028);
insert into sys_role_menu values (1761300000000000003, 1761400000000001029);
insert into sys_role_menu values (1761300000000000003, 1761400000000001030);
insert into sys_role_menu values (1761300000000000003, 1761400000000001031);
insert into sys_role_menu values (1761300000000000003, 1761400000000001032);
insert into sys_role_menu values (1761300000000000003, 1761400000000001033);
insert into sys_role_menu values (1761300000000000003, 1761400000000001034);
insert into sys_role_menu values (1761300000000000003, 1761400000000001035);
insert into sys_role_menu values (1761300000000000003, 1761400000000001036);
insert into sys_role_menu values (1761300000000000003, 1761400000000001037);
insert into sys_role_menu values (1761300000000000003, 1761400000000001038);
insert into sys_role_menu values (1761300000000000003, 1761400000000001039);
insert into sys_role_menu values (1761300000000000003, 1761400000000001040);
insert into sys_role_menu values (1761300000000000003, 1761400000000001041);
insert into sys_role_menu values (1761300000000000003, 1761400000000001042);
insert into sys_role_menu values (1761300000000000003, 1761400000000001043);
insert into sys_role_menu values (1761300000000000003, 1761400000000001044);
insert into sys_role_menu values (1761300000000000003, 1761400000000001045);
insert into sys_role_menu values (1761300000000000003, 1761400000000001050);
insert into sys_role_menu values (1761300000000000003, 1761400000000001061);
insert into sys_role_menu values (1761300000000000003, 1761400000000001062);
insert into sys_role_menu values (1761300000000000003, 1761400000000001063);
insert into sys_role_menu values (1761300000000000003, 1761400000000001064);
insert into sys_role_menu values (1761300000000000003, 1761400000000001065);
insert into sys_role_menu values (1761300000000000003, 1761400000000001600);
insert into sys_role_menu values (1761300000000000003, 1761400000000001601);
insert into sys_role_menu values (1761300000000000003, 1761400000000001602);
insert into sys_role_menu values (1761300000000000003, 1761400000000001603);
insert into sys_role_menu values (1761300000000000003, 1761400000000001620);
insert into sys_role_menu values (1761300000000000003, 1761400000000001621);
insert into sys_role_menu values (1761300000000000003, 1761400000000001622);
insert into sys_role_menu values (1761300000000000003, 1761400000000001623);
insert into sys_role_menu values (1761300000000000003, 1761400000000011616);
insert into sys_role_menu values (1761300000000000003, 1761400000000011618);
insert into sys_role_menu values (1761300000000000003, 1761400000000011619);
insert into sys_role_menu values (1761300000000000003, 1761400000000011622);
insert into sys_role_menu values (1761300000000000003, 1761400000000011623);
insert into sys_role_menu values (1761300000000000003, 1761400000000011629);
insert into sys_role_menu values (1761300000000000003, 1761400000000011632);
insert into sys_role_menu values (1761300000000000003, 1761400000000011633);
insert into sys_role_menu values (1761300000000000003, 1761400000000011638);
insert into sys_role_menu values (1761300000000000003, 1761400000000011639);
insert into sys_role_menu values (1761300000000000003, 1761400000000011640);
insert into sys_role_menu values (1761300000000000003, 1761400000000011641);
insert into sys_role_menu values (1761300000000000003, 1761400000000011642);
insert into sys_role_menu values (1761300000000000003, 1761400000000011643);
insert into sys_role_menu values (1761300000000000003, 1761400000000011701);
insert into sys_role_menu values (1761300000000000004, 1761400000000000005);
insert into sys_role_menu values (1761300000000000004, 1761400000000001500);
insert into sys_role_menu values (1761300000000000004, 1761400000000001501);
insert into sys_role_menu values (1761300000000000004, 1761400000000001502);
insert into sys_role_menu values (1761300000000000004, 1761400000000001503);
insert into sys_role_menu values (1761300000000000004, 1761400000000001504);
insert into sys_role_menu values (1761300000000000004, 1761400000000001505);
insert into sys_role_menu values (1761300000000000004, 1761400000000001506);
insert into sys_role_menu values (1761300000000000004, 1761400000000001507);
insert into sys_role_menu values (1761300000000000004, 1761400000000001508);
insert into sys_role_menu values (1761300000000000004, 1761400000000001509);
insert into sys_role_menu values (1761300000000000004, 1761400000000001510);
insert into sys_role_menu values (1761300000000000004, 1761400000000001511);

-- ----------------------------
-- 8、角色和部门关联表  角色1-N部门
-- ----------------------------
create table sys_role_dept (
    role_id   bigint(20) not null comment '角色ID',
    dept_id   bigint(20) not null comment '部门ID',
    primary key(role_id, dept_id)
) engine=innodb comment = '角色和部门关联表';

-- ----------------------------
-- 9、用户与岗位关联表  用户1-N岗位
-- ----------------------------
create table sys_user_post
(
    user_id   bigint(20) not null comment '用户ID',
    post_id   bigint(20) not null comment '岗位ID',
    primary key (user_id, post_id)
) engine=innodb comment = '用户与岗位关联表';

-- ----------------------------
-- 初始化-用户与岗位关联表数据
-- ----------------------------
insert into sys_user_post values (1761100000000000001, 1761200000000000001);

-- ----------------------------
-- 10、操作日志记录
-- ----------------------------
create table sys_oper_log (
    oper_id           bigint(20)      not null                   comment '日志主键',
    title             varchar(50)     default ''                 comment '模块标题',
    business_type     int(2)          default 0                  comment '业务类型（0其它 1新增 2修改 3删除）',
    method            varchar(100)    default ''                 comment '方法名称',
    request_method    varchar(10)     default ''                 comment '请求方式',
    operator_type     int(1)          default 0                  comment '操作类别（0其它 1后台用户 2手机端用户）',
    oper_name         varchar(50)     default ''                 comment '操作人员',
    user_id           bigint(20)      default null               comment '操作用户ID',
    dept_id           bigint(20)      default null               comment '操作部门ID',
    dept_name         varchar(50)     default ''                 comment '部门名称',
    client_key        varchar(32)     default ''                 comment '客户端',
    device_type       varchar(32)     default ''                 comment '设备类型',
    browser           varchar(50)     default ''                 comment '浏览器类型',
    os                varchar(50)     default ''                 comment '操作系统',
    oper_url          varchar(255)    default ''                 comment '请求URL',
    oper_ip           varchar(128)    default ''                 comment '主机地址',
    oper_location     varchar(255)    default ''                 comment '操作地点',
    oper_param        varchar(4000)   default ''                 comment '请求参数',
    json_result       varchar(4000)   default ''                 comment '返回参数',
    status            int(1)          default 0                  comment '操作状态（0正常 1异常）',
    error_msg         varchar(4000)   default ''                 comment '错误消息',
    oper_time         datetime                                   comment '操作时间',
    cost_time         bigint(20)      default 0                  comment '消耗时间',
    primary key (oper_id),
    key idx_sys_oper_log_bt (business_type),
    key idx_sys_oper_log_uid (user_id),
    key idx_sys_oper_log_s  (status),
    key idx_sys_oper_log_ot (oper_time)
) engine=innodb comment = '操作日志记录';


-- ----------------------------
-- 11、字典类型表
-- ----------------------------
create table sys_dict_type
(
    dict_id          bigint(20)      not null                   comment '字典主键',
    dict_name        varchar(100)    default ''                 comment '字典名称',
    dict_type        varchar(100)    default ''                 comment '字典类型',
    create_dept      bigint(20)      default null               comment '创建部门',
    create_by        bigint(20)      default null               comment '创建者',
    create_time      datetime                                   comment '创建时间',
    update_by        bigint(20)      default null               comment '更新者',
    update_time      datetime                                   comment '更新时间',
    remark           varchar(500)    default null               comment '备注',
    primary key (dict_id),
    unique (dict_type)
) engine=innodb comment = '字典类型表';

insert into sys_dict_type values(1761500000000000001, '用户性别', 'sys_user_gender', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '用户性别列表');
insert into sys_dict_type values(1761500000000000002, '菜单状态', 'sys_show_hide', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '菜单状态列表');
insert into sys_dict_type values(1761500000000000003, '系统开关', 'sys_normal_disable', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '系统开关列表');
insert into sys_dict_type values(1761500000000000006, '系统是否', 'sys_yes_no', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '系统是否列表');
insert into sys_dict_type values(1761500000000000007, '通知类型', 'sys_notice_type', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '通知类型列表');
insert into sys_dict_type values(1761500000000000008, '通知状态', 'sys_notice_status', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '通知状态列表');
insert into sys_dict_type values(1761500000000000009, '操作类型', 'sys_oper_type', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '操作类型列表');
insert into sys_dict_type values(1761500000000000010, '系统状态', 'sys_common_status', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '登录状态列表');
insert into sys_dict_type values(1761500000000000011, '授权类型', 'sys_grant_type', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '认证授权类型');
insert into sys_dict_type values(1761500000000000012, '设备类型', 'sys_device_type', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '客户端设备类型');


-- ----------------------------
-- 12、字典数据表
-- ----------------------------
create table sys_dict_data
(
    dict_code        bigint(20)      not null                   comment '字典编码',
    dict_sort        int(4)          default 0                  comment '字典排序',
    dict_label       varchar(100)    default ''                 comment '字典标签',
    dict_value       varchar(100)    default ''                 comment '字典键值',
    dict_type        varchar(100)    default ''                 comment '字典类型',
    css_class        varchar(100)    default null               comment '样式属性（其他样式扩展）',
    list_class       varchar(100)    default null               comment '表格回显样式',
    is_default       char(1)         default 'N'                comment '是否默认（Y是 N否）',
    create_dept      bigint(20)      default null               comment '创建部门',
    create_by        bigint(20)      default null               comment '创建者',
    create_time      datetime                                   comment '创建时间',
    update_by        bigint(20)      default null               comment '更新者',
    update_time      datetime                                   comment '更新时间',
    remark           varchar(500)    default null               comment '备注',
    primary key (dict_code),
    key idx_sys_dict_data_type (dict_type)
) engine=innodb comment = '字典数据表';

insert into sys_dict_data values(1761600000000000001, 1, '男', '0', 'sys_user_gender', '', '', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '性别男');
insert into sys_dict_data values(1761600000000000002, 2, '女', '1', 'sys_user_gender', '', '', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '性别女');
insert into sys_dict_data values(1761600000000000003, 3, '未知', '2', 'sys_user_gender', '', '', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '性别未知');
insert into sys_dict_data values(1761600000000000004, 1, '显示', '0', 'sys_show_hide', '', 'primary', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '显示菜单');
insert into sys_dict_data values(1761600000000000005, 2, '隐藏', '1', 'sys_show_hide', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '隐藏菜单');
insert into sys_dict_data values(1761600000000000006, 1, '正常', '0', 'sys_normal_disable', '', 'primary', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '正常状态');
insert into sys_dict_data values(1761600000000000007, 2, '停用', '1', 'sys_normal_disable', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '停用状态');
insert into sys_dict_data values(1761600000000000012, 1, '是', 'Y', 'sys_yes_no', '', 'primary', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '系统默认是');
insert into sys_dict_data values(1761600000000000013, 2, '否', 'N', 'sys_yes_no', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '系统默认否');
insert into sys_dict_data values(1761600000000000014, 1, '通知', '1', 'sys_notice_type', '', 'warning', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '通知');
insert into sys_dict_data values(1761600000000000015, 2, '公告', '2', 'sys_notice_type', '', 'success', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '公告');
insert into sys_dict_data values(1761600000000000016, 1, '正常', '0', 'sys_notice_status', '', 'primary', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '正常状态');
insert into sys_dict_data values(1761600000000000017, 2, '关闭', '1', 'sys_notice_status', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '关闭状态');
insert into sys_dict_data values(1761600000000000029, 99, '其他', '0', 'sys_oper_type', '', 'info', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '其他操作');
insert into sys_dict_data values(1761600000000000018, 1, '新增', '1', 'sys_oper_type', '', 'info', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '新增操作');
insert into sys_dict_data values(1761600000000000019, 2, '修改', '2', 'sys_oper_type', '', 'info', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '修改操作');
insert into sys_dict_data values(1761600000000000020, 3, '删除', '3', 'sys_oper_type', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '删除操作');
insert into sys_dict_data values(1761600000000000021, 4, '授权', '4', 'sys_oper_type', '', 'primary', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '授权操作');
insert into sys_dict_data values(1761600000000000022, 5, '导出', '5', 'sys_oper_type', '', 'warning', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '导出操作');
insert into sys_dict_data values(1761600000000000023, 6, '导入', '6', 'sys_oper_type', '', 'warning', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '导入操作');
insert into sys_dict_data values(1761600000000000024, 7, '强退', '7', 'sys_oper_type', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '强退操作');
insert into sys_dict_data values(1761600000000000025, 8, '生成代码', '8', 'sys_oper_type', '', 'warning', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '生成操作');
insert into sys_dict_data values(1761600000000000026, 9, '清空数据', '9', 'sys_oper_type', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '清空操作');
insert into sys_dict_data values(1761600000000000027, 1, '成功', '0', 'sys_common_status', '', 'primary', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '正常状态');
insert into sys_dict_data values(1761600000000000028, 2, '失败', '1', 'sys_common_status', '', 'danger', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '停用状态');
insert into sys_dict_data values(1761600000000000030, 0, '密码认证', 'password', 'sys_grant_type', 'el-check-tag', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '密码认证');
insert into sys_dict_data values(1761600000000000031, 0, '短信认证', 'sms', 'sys_grant_type', 'el-check-tag', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '短信认证');
insert into sys_dict_data values(1761600000000000032, 0, '邮件认证', 'email', 'sys_grant_type', 'el-check-tag', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '邮件认证');
insert into sys_dict_data values(1761600000000000033, 0, '小程序认证', 'xcx', 'sys_grant_type', 'el-check-tag', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '小程序认证');
insert into sys_dict_data values(1761600000000000034, 0, '三方登录认证', 'social', 'sys_grant_type', 'el-check-tag', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '三方登录认证');
insert into sys_dict_data values(1761600000000000035, 0, 'PC', 'pc', 'sys_device_type', '', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, 'PC');
insert into sys_dict_data values(1761600000000000036, 0, '安卓', 'android', 'sys_device_type', '', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '安卓');
insert into sys_dict_data values(1761600000000000037, 0, 'iOS', 'ios', 'sys_device_type', '', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, 'iOS');
insert into sys_dict_data values(1761600000000000038, 0, '小程序', 'xcx', 'sys_device_type', '', 'default', 'N', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '小程序');


-- ----------------------------
-- 13、参数配置表
-- ----------------------------
create table sys_config (
    config_id         bigint(20)      not null                   comment '参数主键',
    config_name       varchar(100)    default ''                 comment '参数名称',
    config_key        varchar(100)    default ''                 comment '参数键名',
    config_value      varchar(500)    default ''                 comment '参数键值',
    config_type       char(1)         default 'N'                comment '系统内置（Y是 N否）',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    remark            varchar(500)    default null               comment '备注',
    primary key (config_id)
) engine=innodb comment = '参数配置表';

insert into sys_config values(1761700000000000001, '用户管理-账号初始密码', 'sys.user.initPassword', '123456', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '初始化密码 123456');
insert into sys_config values(1761700000000000002, '账号自助-是否开启用户注册功能', 'sys.account.registerUser', 'false', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '是否开启注册用户功能（true开启，false关闭）');
insert into sys_config values(1761700000000000003, 'OSS预览列表资源开关', 'sys.oss.previewListResource', 'true', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, 'true:开启, false:关闭');
insert into sys_config values(1761700000000000010, '品牌外观-项目名称', 'sys.brand.name', 'MaoMaoAgent 智能工作台', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '站点品牌与外观配置');
insert into sys_config values(1761700000000000011, '品牌外观-项目简称', 'sys.brand.shortName', 'MaoMaoAgent', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '站点品牌与外观配置');
insert into sys_config values(1761700000000000012, '品牌外观-英文副标语', 'sys.brand.subtitle', 'MAOMAO AI WORKSPACE', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '站点品牌与外观配置');
insert into sys_config values(1761700000000000013, '品牌外观-自定义Logo文件', 'sys.brand.logoFile', '', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '站点品牌与外观配置');
insert into sys_config values(1761700000000000014, '品牌外观-Logo版本号', 'sys.brand.logoVersion', '', 'Y', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '站点品牌与外观配置');


-- ----------------------------
-- 14、系统访问记录
-- ----------------------------
create table sys_login_info (
    info_id        bigint(20)     not null                  comment '访问ID',
    user_name      varchar(50)    default ''                comment '用户账号',
    client_key     varchar(32)    default ''                comment '客户端',
    device_type    varchar(32)    default ''                comment '设备类型',
    ipaddr         varchar(128)   default ''                comment '登录IP地址',
    login_location varchar(255)   default ''                comment '登录地点',
    browser        varchar(50)    default ''                comment '浏览器类型',
    os             varchar(50)    default ''                comment '操作系统',
    status         char(1)        default '0'               comment '登录状态（0正常 1异常）',
    msg            varchar(255)   default ''                comment '提示消息',
    login_time     datetime                                 comment '访问时间',
    primary key (info_id),
    key idx_sys_login_info_s  (status),
    key idx_sys_login_info_lt (login_time)
) engine=innodb comment = '系统访问记录';


-- ----------------------------
-- 17、通知公告表
-- ----------------------------
create table sys_notice (
    notice_id         bigint(20)      not null                   comment '公告ID',
    notice_title      varchar(50)     not null                   comment '公告标题',
    notice_type       char(1)         not null                   comment '公告类型（1通知 2公告）',
    notice_content    longblob        default null               comment '公告内容',
    status            char(1)         default '0'                comment '公告状态（0正常 1关闭）',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    remark            varchar(255)    default null               comment '备注',
    primary key (notice_id)
) engine=innodb comment = '通知公告表';

-- ----------------------------
-- 初始化-公告信息表数据
-- ----------------------------
insert into sys_notice values(1761800000000000001, '温馨提醒：2018-07-01 新版本发布啦', '2', '新版本内容', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '管理员');
insert into sys_notice values(1761800000000000002, '维护通知：2018-07-01 系统凌晨维护', '1', '维护内容', '0', 1761000000000000103, 1761100000000000001, sysdate(), null, null, '管理员');


-- ----------------------------
-- 18、消息记录表
-- ----------------------------
create table sys_message (
    message_id        bigint(20)      not null                   comment '消息ID',
    category          varchar(20)     not null                   comment '消息分组(system/notice/workflow)',
    type              varchar(20)     not null                   comment '消息类型',
    source            varchar(20)     not null                   comment '消息来源',
    title             varchar(100)    default ''                 comment '标题',
    message           varchar(500)    default ''                 comment '摘要消息',
    content           longtext                                   comment '详细内容',
    data_json         longtext                                   comment '扩展数据JSON',
    path              varchar(500)    default null               comment '前端跳转路径',
    send_user_ids     varchar(2000)   not null default '0'       comment '目标用户ID串，0表示全局',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    primary key (message_id),
    key idx_sys_message_category_time (category, create_time)
) engine=innodb comment = '消息记录表';


-- ----------------------------
-- 19、代码生成业务表
-- ----------------------------
create table gen_table (
    table_id          bigint(20)      not null                   comment '编号',
    data_name         varchar(200)    default ''                 comment '数据源名称',
    table_name        varchar(200)    default ''                 comment '表名称',
    table_comment     varchar(500)    default ''                 comment '表描述',
    class_name        varchar(100)    default ''                 comment '实体类名称',
    tpl_category      varchar(200)    default 'crud'             comment '使用的模板（crud单表操作 tree树表操作）',
    frontend_type     varchar(50)     default 'vue'              comment '前端模板类型，对应 vm 下的模板目录',
    package_name      varchar(100)                               comment '生成包路径',
    module_name       varchar(30)                                comment '生成模块名',
    business_name     varchar(30)                                comment '生成业务名',
    function_name     varchar(50)                                comment '生成功能名',
    function_author   varchar(50)                                comment '生成功能作者',
    gen_type          char(1)         default '0'                comment '生成代码方式（0zip压缩包 1自定义路径）',
    gen_path          varchar(200)    default '/'                comment '生成路径（不填默认项目路径）',
    options           varchar(1000)                              comment '其它生成选项',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    remark            varchar(500)    default null               comment '备注',
    primary key (table_id)
) engine=innodb comment = '代码生成业务表';


-- ----------------------------
-- 19、代码生成业务表字段
-- ----------------------------
create table gen_table_column (
    column_id         bigint(20)      not null                   comment '编号',
    table_id          bigint(20)                                 comment '归属表编号',
    column_name       varchar(200)                               comment '列名称',
    column_comment    varchar(500)                               comment '列描述',
    column_type       varchar(100)                               comment '列类型',
    java_type         varchar(500)                               comment 'JAVA类型',
    java_field        varchar(200)                               comment 'JAVA字段名',
    is_pk             char(1)                                    comment '是否主键（1是）',
    is_increment      char(1)                                    comment '是否自增（1是）',
    is_required       char(1)                                    comment '是否必填（1是）',
    is_insert         char(1)                                    comment '是否为插入字段（1是）',
    is_edit           char(1)                                    comment '是否编辑字段（1是）',
    is_list           char(1)                                    comment '是否列表字段（1是）',
    is_query          char(1)                                    comment '是否查询字段（1是）',
    query_type        varchar(200)    default 'EQ'               comment '查询方式（等于、不等于、大于、小于、范围）',
    html_type         varchar(200)                               comment '显示类型（文本框、文本域、下拉框、复选框、单选框、日期控件）',
    dict_type         varchar(200)    default ''                 comment '字典类型',
    sort              int                                        comment '排序',
    create_dept       bigint(20)      default null               comment '创建部门',
    create_by         bigint(20)      default null               comment '创建者',
    create_time       datetime                                   comment '创建时间',
    update_by         bigint(20)      default null               comment '更新者',
    update_time       datetime                                   comment '更新时间',
    primary key (column_id)
) engine=innodb comment = '代码生成业务表字段';

-- ----------------------------
-- OSS对象存储表
-- ----------------------------
create table sys_oss (
    oss_id          bigint(20)   not null                   comment '对象存储主键',
    file_name       varchar(255) not null default ''        comment '文件名',
    original_name   varchar(255) not null default ''        comment '原名',
    file_suffix     varchar(10)  not null default ''        comment '文件后缀名',
    url             varchar(500) not null                   comment 'URL地址',
    ext1            text                  default null      comment '扩展字段',
    create_dept     bigint(20)            default null      comment '创建部门',
    create_time     datetime              default null      comment '创建时间',
    create_by       bigint(20)            default null      comment '上传人',
    update_time     datetime              default null      comment '更新时间',
    update_by       bigint(20)            default null      comment '更新人',
    service         varchar(20)  not null default 'minio'   comment '服务商',
    primary key (oss_id)
) engine=innodb comment ='OSS对象存储表';

-- ----------------------------
-- OSS对象存储动态配置表
-- ----------------------------
create table sys_oss_config (
    oss_config_id   bigint(20)    not null                  comment '主键',
    config_key      varchar(20)   not null  default ''      comment '配置key',
    access_key      varchar(255)            default ''      comment 'accessKey',
    secret_key      varchar(255)            default ''      comment '秘钥',
    bucket_name     varchar(255)            default ''      comment '桶名称',
    prefix          varchar(255)            default ''      comment '前缀',
    endpoint        varchar(255)            default ''      comment '访问站点',
    domain_url      varchar(255)            default ''      comment '自定义域名',
    is_https        char(1)                 default 'N'     comment '是否https（Y=是,N=否）',
    region          varchar(255)            default ''      comment '域',
    access_policy   char(1)       not null  default '1'     comment '桶权限类型(0=private 1=public 2=custom)',
    status          char(1)                 default 'N'     comment '是否默认（Y=是,N=否）',
    ext1            varchar(255)            default ''      comment '扩展字段',
    create_dept     bigint(20)              default null    comment '创建部门',
    create_by       bigint(20)              default null    comment '创建者',
    create_time     datetime                default null    comment '创建时间',
    update_by       bigint(20)              default null    comment '更新者',
    update_time     datetime                default null    comment '更新时间',
    remark          varchar(500)            default null    comment '备注',
    primary key (oss_config_id)
) engine=innodb comment='对象存储配置表';

insert into sys_oss_config values (1761900000000000001, 'minio', 'ruoyi', 'ruoyi123', 'ruoyi', '', '127.0.0.1:9000', '', 'N', '', '1', 'Y', '', 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate(), null);
insert into sys_oss_config values (1761900000000000002, 'qiniu', 'XXXXXXXXXXXXXXX', 'XXXXXXXXXXXXXXX', 'ruoyi', '', 's3-cn-north-1.qiniucs.com', '', 'N', '', '1', 'N', '', 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate(), null);
insert into sys_oss_config values (1761900000000000003, 'aliyun', 'XXXXXXXXXXXXXXX', 'XXXXXXXXXXXXXXX', 'ruoyi', '', 'oss-cn-beijing.aliyuncs.com', '', 'N', '', '1', 'N', '', 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate(), null);
insert into sys_oss_config values (1761900000000000004, 'qcloud', 'XXXXXXXXXXXXXXX', 'XXXXXXXXXXXXXXX', 'ruoyi-1240000000', '', 'cos.ap-beijing.myqcloud.com', '', 'N', 'ap-beijing', '1', 'N', '', 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate(), null);
insert into sys_oss_config values (1761900000000000005, 'image', 'ruoyi', 'ruoyi123', 'ruoyi', 'image', '127.0.0.1:9000', '', 'N', '', '1', 'N', '', 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate(), null);

-- ----------------------------
-- 系统授权表
-- ----------------------------
create table sys_client (
    id                  bigint(20)    not null            comment 'id',
    client_id           varchar(64)   default null        comment '客户端id',
    client_key          varchar(32)   default null        comment '客户端key',
    client_secret       varchar(255)  default null        comment '客户端秘钥',
    grant_type          varchar(255)  default null        comment '授权类型',
    device_type         varchar(32)   default null        comment '设备类型',
    access_path         varchar(2000) default null        comment '允许访问路径',
    ip_whitelist        varchar(1000) default null        comment 'IP白名单',
    active_timeout      int(11)       default 1800        comment 'token活跃超时时间',
    timeout             int(11)       default 604800      comment 'token固定超时',
    status              char(1)       default '0'         comment '状态（0正常 1停用）',
    del_flag            char(1)       default '0'         comment '删除标志（0代表存在 1代表删除）',
    create_dept         bigint(20)    default null        comment '创建部门',
    create_by           bigint(20)    default null        comment '创建者',
    create_time         datetime      default null        comment '创建时间',
    update_by           bigint(20)    default null        comment '更新者',
    update_time         datetime      default null        comment '更新时间',
    primary key (id)
) engine=innodb comment='系统授权表';

insert into sys_client values (1762000000000000001, 'e5cd7e4891bf95d1d19206ce24a7b32e', 'pc', 'pc123', 'password,social', 'pc', null, null, 1800, 604800, 0, 0, 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate());
insert into sys_client values (1762000000000000002, '428a8310cd442757ae699df5d894f051', 'app', 'app123', 'password,sms,social', 'android', '/app/**', null, 1800, 604800, 0, 0, 1761000000000000103, 1761100000000000001, sysdate(), 1761100000000000001, sysdate());


CREATE TABLE test_demo
(
    id          bigint(0)    NOT NULL COMMENT '主键',
    dept_id     bigint(0)    NULL DEFAULT NULL COMMENT '部门id',
    user_id     bigint(0)    NULL DEFAULT NULL COMMENT '用户id',
    order_num   int(0)       NULL DEFAULT 0 COMMENT '排序号',
    test_key    varchar(255) NULL DEFAULT NULL COMMENT 'key键',
    value       varchar(255) NULL DEFAULT NULL COMMENT '值',
    version     int(0)       NULL DEFAULT 0 COMMENT '版本',
    create_dept bigint(0)    NULL DEFAULT NULL COMMENT '创建部门',
    create_time datetime(0)  NULL DEFAULT NULL COMMENT '创建时间',
    create_by   bigint(0)    NULL DEFAULT NULL COMMENT '创建人',
    update_time datetime(0)  NULL DEFAULT NULL COMMENT '更新时间',
    update_by   bigint(0)    NULL DEFAULT NULL COMMENT '更新人',
    del_flag    int(0)       NULL DEFAULT 0 COMMENT '删除标志',
    PRIMARY KEY (id) USING BTREE
) ENGINE = InnoDB COMMENT = '测试单表';

CREATE TABLE test_tree
(
    id          bigint(0)    NOT NULL COMMENT '主键',
    parent_id   bigint(0)    NULL DEFAULT 0 COMMENT '父id',
    dept_id     bigint(0)    NULL DEFAULT NULL COMMENT '部门id',
    user_id     bigint(0)    NULL DEFAULT NULL COMMENT '用户id',
    tree_name   varchar(255) NULL DEFAULT NULL COMMENT '值',
    version     int(0)       NULL DEFAULT 0 COMMENT '版本',
    create_dept bigint(0)    NULL DEFAULT NULL COMMENT '创建部门',
    create_time datetime(0)  NULL DEFAULT NULL COMMENT '创建时间',
    create_by   bigint(0)    NULL DEFAULT NULL COMMENT '创建人',
    update_time datetime(0)  NULL DEFAULT NULL COMMENT '更新时间',
    update_by   bigint(0)    NULL DEFAULT NULL COMMENT '更新人',
    del_flag    int(0)       NULL DEFAULT 0 COMMENT '删除标志',
    PRIMARY KEY (id) USING BTREE
) ENGINE = InnoDB COMMENT = '测试树表';

INSERT INTO test_demo VALUES (1762100000000000001, 1761000000000000102, 1761100000000000004, 1, '测试数据权限', '测试', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000002, 1761000000000000102, 1761100000000000003, 2, '子节点1', '111', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000003, 1761000000000000102, 1761100000000000003, 3, '子节点2', '222', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000004, 1761000000000000108, 1761100000000000004, 4, '测试数据', 'demo', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000005, 1761000000000000108, 1761100000000000003, 13, '子节点11', '1111', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000006, 1761000000000000108, 1761100000000000003, 12, '子节点22', '2222', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000007, 1761000000000000108, 1761100000000000003, 11, '子节点33', '3333', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000008, 1761000000000000108, 1761100000000000003, 10, '子节点44', '4444', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000009, 1761000000000000108, 1761100000000000003, 9, '子节点55', '5555', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000010, 1761000000000000108, 1761100000000000003, 8, '子节点66', '6666', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000011, 1761000000000000108, 1761100000000000003, 7, '子节点77', '7777', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000012, 1761000000000000108, 1761100000000000003, 6, '子节点88', '8888', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_demo VALUES (1762100000000000013, 1761000000000000108, 1761100000000000003, 5, '子节点99', '9999', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);

INSERT INTO test_tree VALUES (1762200000000000001, 0, 1761000000000000102, 1761100000000000004, '测试数据权限', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000002, 1762200000000000001, 1761000000000000102, 1761100000000000003, '子节点1', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000003, 1762200000000000002, 1761000000000000102, 1761100000000000003, '子节点2', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000004, 0, 1761000000000000108, 1761100000000000004, '测试树1', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000005, 1762200000000000004, 1761000000000000108, 1761100000000000003, '子节点11', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000006, 1762200000000000004, 1761000000000000108, 1761100000000000003, '子节点22', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000007, 1762200000000000004, 1761000000000000108, 1761100000000000003, '子节点33', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000008, 1762200000000000005, 1761000000000000108, 1761100000000000003, '子节点44', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000009, 1762200000000000006, 1761000000000000108, 1761100000000000003, '子节点55', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000010, 1762200000000000007, 1761000000000000108, 1761100000000000003, '子节点66', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000011, 1762200000000000007, 1761000000000000108, 1761100000000000003, '子节点77', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000012, 1762200000000000010, 1761000000000000108, 1761100000000000003, '子节点88', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
INSERT INTO test_tree VALUES (1762200000000000013, 1762200000000000010, 1761000000000000108, 1761100000000000003, '子节点99', 0, 1761000000000000103, sysdate(), 1761100000000000001, NULL, NULL, 0);
-- <<< END ry_vue.sql

-- >>> BEGIN multi_agent_mysql.sql
-- ============================================================
-- Multi-Agent Platform (RuoYi-Vue-Plus 6.1.0 + DeepSeek Harness)
-- MySQL 8.0+ Schema & Initial Data
-- Table prefix: ma_ (avoids collision with sys_* and sai_*)
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ----------------------------
-- 1. Agent 注册表（主 Agent / 平台内配置型子 Agent / 外部独立服务型子 Agent）
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_agent (
    id                 BIGINT        NOT NULL COMMENT '主键ID（雪花ID）',
    agent_code         VARCHAR(64)   NOT NULL COMMENT '唯一编码（kebab-case，如 main-brain / finance-sub）',
    agent_name         VARCHAR(100)  NOT NULL COMMENT 'Agent名称',
    agent_role         VARCHAR(16)   NOT NULL DEFAULT 'SUB' COMMENT '角色类型: MAIN=主脑, SUB=子Agent',
    agent_type         VARCHAR(16)   NOT NULL DEFAULT 'CONFIG' COMMENT '形态: CONFIG=平台内配置型, EXTERNAL=外部独立服务型',
    protocol           VARCHAR(20)   NOT NULL DEFAULT 'NATIVE' COMMENT '协议: NATIVE / A2A / MCP / HTTP_SSE',
    description        VARCHAR(1000) NOT NULL DEFAULT '' COMMENT '能力与路由描述（供主脑拆解委派决策）',
    model_provider     VARCHAR(64)   DEFAULT 'deepseek' COMMENT '模型提供方（如 deepseek / openai）',
    model_name         VARCHAR(100)  DEFAULT 'deepseek-chat' COMMENT '模型名称',
    system_prompt      TEXT          COMMENT '系统提示词（CONFIG/MAIN 使用）',
    endpoint_url       VARCHAR(500)  DEFAULT NULL COMMENT '外部子Agent基础地址（EXTERNAL 使用）',
    agent_card_json    LONGTEXT      COMMENT 'A2A Agent Card 探测快照 JSON',
    auth_type          VARCHAR(20)   NOT NULL DEFAULT 'NONE' COMMENT '鉴权方式: NONE / BEARER / API_KEY / INTERNAL_JWT',
    auth_header        VARCHAR(100)  DEFAULT 'Authorization' COMMENT '鉴权请求头名称',
    auth_secret_enc    VARCHAR(1000) DEFAULT NULL COMMENT '鉴权密钥（AES加密存储）',
    pass_user_jwt      CHAR(1)       NOT NULL DEFAULT '1' COMMENT '是否透传当前员工短期JWT（1是 0否）',
    share_sandbox      CHAR(1)       NOT NULL DEFAULT '1' COMMENT '是否共享主会话沙箱（1是 0否）',
    enable_sandbox     CHAR(1)       NOT NULL DEFAULT '1' COMMENT '是否允许沙箱跑脚本/文件操作（1是 0否）',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT '可见范围: ALL / DEPT / ROLE / PRIVATE',
    health_status      VARCHAR(16)   NOT NULL DEFAULT 'UNKNOWN' COMMENT '健康状态: UP / DOWN / UNKNOWN',
    last_check_time    DATETIME      DEFAULT NULL COMMENT '最近探活时间',
    status             CHAR(1)       NOT NULL DEFAULT '0' COMMENT '状态（0正常 1停用）',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0' COMMENT '删除标志（0正常 1删除）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by          BIGINT        DEFAULT NULL COMMENT '更新者',
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    remark             VARCHAR(500)  DEFAULT '' COMMENT '备注',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_agent_code (agent_code),
    KEY idx_ma_agent_role_status (agent_role, status, del_flag),
    KEY idx_ma_agent_scope (scope_type, create_dept, create_by)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多Agent注册管理表';

-- ----------------------------
-- 2. Skill 技能包管理表
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_skill (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    skill_key          VARCHAR(64)   NOT NULL COMMENT '技能唯一标识（kebab-case，符合 dsh-skill 命名规范）',
    skill_name         VARCHAR(100)  NOT NULL COMMENT '技能名称',
    description        VARCHAR(1000) NOT NULL DEFAULT '' COMMENT '路由描述（给模型判断是否加载）',
    when_to_use        VARCHAR(1000) DEFAULT '' COMMENT '触发时机说明',
    skill_md_content   LONGTEXT      NOT NULL COMMENT 'SKILL.md 正文指令',
    package_oss_id     BIGINT        DEFAULT NULL COMMENT '附带脚本/资源压缩包 sys_oss.oss_id',
    package_storage_path VARCHAR(500) DEFAULT NULL COMMENT '技能包存储路径（oss://... 或本地路径）',
    package_sha256     VARCHAR(64) DEFAULT NULL COMMENT '技能包 SHA-256',
    package_size       BIGINT DEFAULT 0 COMMENT '技能包字节大小',
    has_scripts        CHAR(1) NOT NULL DEFAULT '0' COMMENT '是否包含可执行脚本（1是 0否）',
    file_manifest_json LONGTEXT DEFAULT NULL COMMENT '技能包文件清单 JSON',
    version            VARCHAR(32)   NOT NULL DEFAULT '1.0.0' COMMENT '版本号',
    risk_level         VARCHAR(16)   NOT NULL DEFAULT 'LOW' COMMENT '风险等级: LOW / MEDIUM / HIGH',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT '可见范围: ALL / DEPT / ROLE / PRIVATE',
    status             CHAR(1)       NOT NULL DEFAULT '0' COMMENT '状态（0正常 1停用）',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0' COMMENT '删除标志（0正常 1删除）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by          BIGINT        DEFAULT NULL COMMENT '更新者',
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    remark             VARCHAR(500)  DEFAULT '' COMMENT '备注',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_skill_key (skill_key),
    KEY idx_ma_skill_scope (scope_type, status, del_flag)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent Skill 技能管理表';

-- ----------------------------
-- 3. MCP Server 注册表
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_mcp_server (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    mcp_code           VARCHAR(64)   NOT NULL COMMENT 'MCP唯一编码',
    mcp_name           VARCHAR(100)  NOT NULL COMMENT 'MCP服务名称',
    transport          VARCHAR(24)   NOT NULL DEFAULT 'STREAMABLE_HTTP' COMMENT '传输协议: STREAMABLE_HTTP / SSE',
    endpoint_url       VARCHAR(500)  NOT NULL COMMENT 'MCP服务地址',
    auth_type          VARCHAR(20)   NOT NULL DEFAULT 'INTERNAL_JWT' COMMENT '鉴权方式: NONE / BEARER / API_KEY / INTERNAL_JWT',
    auth_header        VARCHAR(100)  DEFAULT 'Authorization' COMMENT '鉴权头名称',
    auth_secret_enc    VARCHAR(1000) DEFAULT NULL COMMENT '鉴权密钥（加密）',
    pass_user_jwt      CHAR(1)       NOT NULL DEFAULT '1' COMMENT '是否透传当前员工短期JWT（1是 0否）',
    tools_cache_json   LONGTEXT      COMMENT '探测到的 MCP Tools 清单缓存 JSON',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT '可见范围: ALL / DEPT / ROLE / PRIVATE',
    health_status      VARCHAR(16)   NOT NULL DEFAULT 'UNKNOWN' COMMENT '健康状态: UP / DOWN / UNKNOWN',
    last_check_time    DATETIME      DEFAULT NULL COMMENT '最近探活时间',
    status             CHAR(1)       NOT NULL DEFAULT '0' COMMENT '状态（0正常 1停用）',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0' COMMENT '删除标志（0正常 1删除）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by          BIGINT        DEFAULT NULL COMMENT '更新者',
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    remark             VARCHAR(500)  DEFAULT '' COMMENT '备注',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_mcp_code (mcp_code),
    KEY idx_ma_mcp_scope (scope_type, status, del_flag)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='MCP工具服务注册表';

-- ----------------------------
-- 4. Agent 与 Skill / MCP / SubAgent 绑定关系表
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_agent_binding (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    agent_id           BIGINT        NOT NULL COMMENT '所属Agent ID',
    bind_type          VARCHAR(16)   NOT NULL COMMENT '绑定类型: SKILL / MCP / SUBAGENT',
    target_id          BIGINT        NOT NULL COMMENT '目标资源ID（ma_skill.id / ma_mcp_server.id / ma_agent.id）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_agent_bind (agent_id, bind_type, target_id),
    KEY idx_ma_bind_agent (agent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent资源绑定表';

-- ----------------------------
-- 5. 资源权限授权表（部门 / 角色 / 员工多维度可见范围控制）
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_resource_auth (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    resource_type      VARCHAR(16)   NOT NULL COMMENT '资源类型: AGENT / SKILL / MCP / MODEL',
    resource_id        BIGINT        NOT NULL COMMENT '资源ID',
    target_type        VARCHAR(16)   NOT NULL COMMENT '授权对象类型: DEPT / ROLE / USER',
    target_id          BIGINT        NOT NULL COMMENT '授权对象ID（dept_id / role_id / user_id）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_res_auth (resource_type, resource_id, target_type, target_id),
    KEY idx_ma_auth_target (resource_type, target_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI资源部门与角色授权表';

-- ----------------------------
-- 6. 员工会话表（个人强隔离：user_id + dept_id）
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_session (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    session_key        VARCHAR(64)   NOT NULL COMMENT '会话唯一标识（透传给 Harness Gateway）',
    user_id            BIGINT        NOT NULL COMMENT '所属员工ID（强隔离主键）',
    dept_id            BIGINT        DEFAULT NULL COMMENT '所属部门ID',
    main_agent_id      BIGINT        NOT NULL COMMENT '主脑Agent ID',
    title              VARCHAR(255)  NOT NULL DEFAULT '新对话' COMMENT '会话标题',
    group_name         VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '虚拟工作区分组名，空串表示未分组',
    pinned             CHAR(1)       NOT NULL DEFAULT '0' COMMENT '是否置顶（0否 1是）',
    sandbox_id         VARCHAR(128)  DEFAULT NULL COMMENT '绑定的沙箱实例ID',
    sandbox_mode       VARCHAR(24)   DEFAULT 'LOCAL_ISOLATED' COMMENT '沙箱模式: LOCAL_ISOLATED / DOCKER / K8S',
    sandbox_status     VARCHAR(16)   DEFAULT 'IDLE' COMMENT '沙箱状态: IDLE / RUNNING / STOPPED',
    dsh_log_oss_id     BIGINT        DEFAULT NULL COMMENT '归档的 Harness 事件日志 OSS ID',
    compacted_summary LONGTEXT DEFAULT NULL COMMENT '上下文自动压缩后的结构化交接摘要',
    compacted_until_message_id BIGINT DEFAULT NULL COMMENT '已归并至摘要的最后一条消息ID',
    last_active_time   DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '最后活跃时间',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0' COMMENT '删除标志（0正常 1删除）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by          BIGINT        DEFAULT NULL COMMENT '更新者',
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_session_key (session_key),
    KEY idx_ma_session_user (user_id, del_flag, last_active_time),
    KEY idx_ma_session_dept (dept_id, del_flag)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多Agent员工对话会话表';

-- ----------------------------
-- 7. 会话消息表
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_message (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    session_id         BIGINT        NOT NULL COMMENT '会话ID（ma_session.id）',
    user_id            BIGINT        NOT NULL COMMENT '所属员工ID（防越权冗余字段）',
    role               VARCHAR(16)   NOT NULL COMMENT '角色: USER / ASSISTANT',
    content            LONGTEXT      COMMENT '消息正文（Markdown）',
    thinking           LONGTEXT      COMMENT '主脑思考过程',
    trace_id           VARCHAR(64)   DEFAULT NULL COMMENT '单轮执行链路ID',
    prompt_tokens      INT           DEFAULT 0 COMMENT '输入Token数',
    completion_tokens  INT           DEFAULT 0 COMMENT '输出Token数',
    step_count         INT           DEFAULT 0 COMMENT '模型执行步数',
    ttft_ms            BIGINT        DEFAULT 0 COMMENT '首Token延迟（毫秒）',
    llm_ms             BIGINT        DEFAULT 0 COMMENT '模型总耗时（毫秒）',
    tool_ms            BIGINT        DEFAULT 0 COMMENT '工具总耗时（毫秒）',
    cache_read_tokens  INT           DEFAULT 0 COMMENT '缓存命中Token数',
    context_window     INT           DEFAULT 0 COMMENT '上下文窗口Token数',
    cost_ms            BIGINT        DEFAULT 0 COMMENT '执行耗时（毫秒）',
    status             VARCHAR(16)   NOT NULL DEFAULT 'DONE' COMMENT '状态: RUNNING / DONE / FAILED / CANCELLED',
    error_msg          VARCHAR(1000) DEFAULT NULL COMMENT '失败原因',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by          BIGINT        DEFAULT NULL COMMENT '更新者',
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ma_msg_session (session_id, create_time),
    KEY idx_ma_msg_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多Agent会话消息表';

-- ----------------------------
-- 8. 执行轨迹表（主脑思考、脚本执行、Skill加载、子Agent委托）
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_execution_trace (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    session_id         BIGINT        NOT NULL COMMENT '会话ID',
    message_id         BIGINT        NOT NULL COMMENT '关联助手消息ID',
    user_id            BIGINT        NOT NULL COMMENT '所属员工ID',
    trace_id           VARCHAR(64)   NOT NULL COMMENT '单轮链路ID',
    span_id            VARCHAR(64)   NOT NULL COMMENT '节点ID',
    parent_span_id     VARCHAR(64)   DEFAULT NULL COMMENT '父节点ID',
    span_type          VARCHAR(24)   NOT NULL COMMENT '类型: CONTEXT / MODEL / PLAN / SKILL / TOOL / MCP / SCRIPT / SUBAGENT / FILE',
    target_name        VARCHAR(128)  NOT NULL COMMENT '目标名称（如子Agent编码/Skill名/脚本命令）',
    input_json         LONGTEXT      COMMENT '入参摘要JSON',
    output_summary     LONGTEXT      COMMENT '执行输出摘要',
    status             VARCHAR(16)   NOT NULL DEFAULT 'RUNNING' COMMENT '状态: RUNNING / SUCCESS / FAILED',
    duration_ms        BIGINT        DEFAULT 0 COMMENT '耗时（毫秒）',
    started_at_ms      BIGINT        DEFAULT 0 COMMENT '执行开始时间戳（毫秒）',
    meta_json          LONGTEXT      COMMENT '完整事件和执行统计元数据JSON',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_ma_trace_msg (message_id, create_time),
    KEY idx_ma_trace_session (session_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多Agent执行轨迹审计表';

-- ----------------------------
-- 9. 会话文件与沙箱产物表（关联 RuoYi OSS 或本地存储）
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_session_file (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    session_id         BIGINT        NOT NULL COMMENT '会话ID',
    message_id         BIGINT        DEFAULT NULL COMMENT '关联消息ID',
    user_id            BIGINT        NOT NULL COMMENT '所属员工ID（严格本人鉴权下载）',
    dept_id            BIGINT        DEFAULT NULL COMMENT '所属部门ID',
    oss_id             BIGINT        DEFAULT NULL COMMENT 'RuoYi sys_oss.oss_id（使用OSS时）',
    storage_path       VARCHAR(500)  DEFAULT NULL COMMENT '本地/对象存储路径',
    file_name          VARCHAR(255)  NOT NULL COMMENT '原始文件名',
    content_type       VARCHAR(128)  DEFAULT 'application/octet-stream' COMMENT 'MIME类型',
    file_size          BIGINT        DEFAULT 0 COMMENT '文件字节大小',
    sandbox_path       VARCHAR(500)  DEFAULT NULL COMMENT '沙箱内路径（如 /workspace/uploads/a.xlsx）',
    direction          VARCHAR(16)   NOT NULL DEFAULT 'INPUT' COMMENT '方向: INPUT=用户上传, OUTPUT=沙箱产物',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_ma_file_session (session_id, direction),
    KEY idx_ma_file_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多Agent会话附件与沙箱产物表';

-- ----------------------------
-- 10. 模型配置表
-- ----------------------------
CREATE TABLE IF NOT EXISTS ma_model (
    id                 BIGINT        NOT NULL COMMENT '主键ID',
    model_code         VARCHAR(100)  NOT NULL COMMENT '模型唯一编码',
    model_name         VARCHAR(100)  NOT NULL COMMENT '模型显示名称',
    provider           VARCHAR(64)   NOT NULL DEFAULT 'openai-compatible' COMMENT '模型提供商',
    base_url           VARCHAR(500)  DEFAULT NULL COMMENT '独立服务地址',
    api_key_enc        VARCHAR(1000) DEFAULT NULL COMMENT '独立API密钥（加密）',
    context_window     INT           NOT NULL DEFAULT 131072 COMMENT '上下文窗口大小',
    sort_order         INT           NOT NULL DEFAULT 0 COMMENT '显示顺序',
    is_default         CHAR(1)       NOT NULL DEFAULT '0' COMMENT '默认模型（1是 0否）',
    scope_type         VARCHAR(16)   NOT NULL DEFAULT 'ALL' COMMENT '可见范围: ALL / DEPT / ROLE / PRIVATE',
    status             CHAR(1)       NOT NULL DEFAULT '0' COMMENT '状态（0正常 1停用）',
    del_flag           CHAR(1)       NOT NULL DEFAULT '0' COMMENT '删除标志（0正常 1删除）',
    create_dept        BIGINT        DEFAULT NULL COMMENT '创建部门',
    create_by          BIGINT        DEFAULT NULL COMMENT '创建者',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by          BIGINT        DEFAULT NULL COMMENT '更新者',
    update_time        DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    remark             VARCHAR(500)  DEFAULT '' COMMENT '备注',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ma_model_code (model_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型配置表';

-- ============================================================
-- 初始菜单与按钮权限（遵循 RuoYi-Vue-Plus 6.1.0 sys_menu 规范）
-- 菜单ID段：1769000000000000001 ~ 1769000000000000099
-- ============================================================
DELETE FROM sys_menu WHERE menu_id BETWEEN 1769000000000000001 AND 1769000000000000099;

-- 一级目录：多Agent管理 & 会话与数据
INSERT INTO sys_menu VALUES (1769000000000000001, '多Agent管理', 0, 3, 'multiAgent', NULL, '', 'N', 'Y', 'M', '0', '0', '', 'redis-list', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '多Agent主脑调度与治理平台');
INSERT INTO sys_menu VALUES (1769000000000000002, '会话与数据', 0, 4, 'historyAndData', NULL, '', 'N', 'Y', 'M', '0', '0', '', 'server', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '会话审计、Token消耗与用户反馈管理');

-- 二级菜单
INSERT INTO sys_menu VALUES (1769000000000000010, '智能问答工作台', 1769000000000000001, 1, 'workspace', 'multiAgent/workspace/index', '', 'N', 'Y', 'C', '1', '0', 'multiAgent:session:use', 'message', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '员工提问与文件/脚本执行工作台');
INSERT INTO sys_menu VALUES (1769000000000000020, 'Agent管理', 1769000000000000001, 2, 'agent', 'multiAgent/agent/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:agent:list', 'component', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '主脑与子Agent配置及一键接入');
INSERT INTO sys_menu VALUES (1769000000000000030, 'Skill管理', 1769000000000000001, 3, 'skill', 'multiAgent/skill/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:skill:list', 'skill', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, 'Skill技能包与SKILL.md管理');
INSERT INTO sys_menu VALUES (1769000000000000040, 'MCP工具管理', 1769000000000000001, 4, 'mcp', 'multiAgent/mcp/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:mcp:list', 'tool', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, 'MCP工具服务注册与探活');
INSERT INTO sys_menu VALUES (1769000000000000050, '模型管理', 1769000000000000001, 5, 'model', 'multiAgent/model/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:model:list', 'dict', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '模型配置与使用授权');

-- 独立工作台权限：保留隐藏菜单及按钮，继续支持角色授权
INSERT INTO sys_menu VALUES (1769000000000000011, '使用智能问答工作台', 1769000000000000010, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:session:use', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '员工独立工作台访问权限');

-- 按钮权限：Agent管理
INSERT INTO sys_menu VALUES (1769000000000000021, 'Agent查询', 1769000000000000020, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:agent:query', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000022, 'Agent新增', 1769000000000000020, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:agent:add', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000023, 'Agent修改', 1769000000000000020, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:agent:edit', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000024, 'Agent删除', 1769000000000000020, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:agent:remove', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000025, '外部子Agent探测接入', 1769000000000000020, 5, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:agent:discover', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');

-- 按钮权限：Skill管理
INSERT INTO sys_menu VALUES (1769000000000000031, 'Skill查询', 1769000000000000030, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:skill:query', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000032, 'Skill新增', 1769000000000000030, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:skill:add', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000033, 'Skill修改', 1769000000000000030, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:skill:edit', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000034, 'Skill删除', 1769000000000000030, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:skill:remove', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000035, 'Python依赖管理', 1769000000000000030, 5, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:skill:deps', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');

-- 按钮权限：MCP管理
INSERT INTO sys_menu VALUES (1769000000000000041, 'MCP查询', 1769000000000000040, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:mcp:query', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000042, 'MCP新增', 1769000000000000040, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:mcp:add', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000043, 'MCP修改', 1769000000000000040, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:mcp:edit', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000044, 'MCP删除', 1769000000000000040, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:mcp:remove', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');

-- 按钮权限：模型管理
INSERT INTO sys_menu VALUES (1769000000000000051, '模型查询', 1769000000000000050, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:model:query', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000052, '模型新增', 1769000000000000050, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:model:add', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000053, '模型修改', 1769000000000000050, 3, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:model:edit', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');
INSERT INTO sys_menu VALUES (1769000000000000054, '模型删除', 1769000000000000050, 4, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:model:remove', '#', '', '', 1761000000000000103, 1761100000000000001, SYSDATE(), NULL, NULL, '');

-- ============================================================
-- 初始种子数据（3个模型 + 1个默认主脑 + 1个平台内配置型子Agent + 2个默认Skill）
-- ============================================================
INSERT IGNORE INTO ma_model (id, model_code, model_name, sort_order, is_default, create_dept, create_by) VALUES
(1769400000000000001, 'deepseek-chat', 'DeepSeek Chat', 1, '1', 1761000000000000103, 1761100000000000001),
(1769400000000000002, 'deepseek-reasoner', 'DeepSeek Reasoner', 2, '0', 1761000000000000103, 1761100000000000001),
(1769400000000000003, 'qwen-plus', 'Qwen Plus', 3, '0', 1761000000000000103, 1761100000000000001);

INSERT IGNORE INTO ma_agent (
    id, agent_code, agent_name, agent_role, agent_type, protocol, description,
    model_provider, model_name, system_prompt, auth_type, pass_user_jwt, share_sandbox,
    enable_sandbox, scope_type, health_status, status, del_flag, create_dept, create_by, remark
) VALUES
(
    1769100000000000001, 'enterprise-main-brain', '企业智能主脑', 'MAIN', 'CONFIG', 'NATIVE',
    '企业级通用自主主脑：负责任务拆解、沙箱脚本执行、文件分析以及调度各专业子Agent协同完成复杂工作。',
    'deepseek', 'deepseek-chat',
    '你是企业多Agent智能主脑。收到任务后先做清晰的问题拆解：优先复用已授权的 Skill 和专业子Agent，需要处理上传文件或计算可视化时在隔离沙箱编写并执行脚本，最终输出结构化结论并将产物保存至 /workspace/outputs/。',
    'NONE', '1', '1', '1', 'ALL', 'UP', '0', '0', 1761000000000000103, 1761100000000000001, '系统默认主脑'
),
(
    1769100000000000002, 'report-writer-sub', '汇报文档子Agent', 'SUB', 'CONFIG', 'NATIVE',
    '擅长将数据分析结果、业务调研结论整理成结构化 Markdown / HTML 汇报材料与行动清单。',
    'deepseek', 'deepseek-chat',
    '你是专业企业汇报撰写子Agent。请基于主脑传入的上下文和数据，生成条理清晰、重点突出的管理层汇报材料，严禁编造未经验证的数据。',
    'NONE', '1', '1', '0', 'ALL', 'UP', '0', '0', 1761000000000000103, 1761100000000000001, '内置配置型子Agent示例'
);

INSERT IGNORE INTO ma_skill (
    id, skill_key, skill_name, description, when_to_use, skill_md_content,
    version, risk_level, scope_type, status, del_flag, create_dept, create_by, remark
) VALUES
(
    1769200000000000001, 'data-analysis-python', 'Python数据分析与图表技能',
    '在隔离沙箱中使用 Python 对上传的 CSV/Excel/JSON 文件进行清洗、统计汇总与可视化出图。',
    '当用户上传数据文件并要求统计、异常检测或绘制图表时使用。',
    '# Python 数据分析技能\n1. 检查 `/workspace/uploads/` 中的输入文件并确认编码与列名。\n2. 编写可复现的 Python 脚本输出核心统计指标。\n3. 将生成的图表或汇总文件保存到 `/workspace/outputs/` 目录以便系统自动回传。',
    '1.0.0', 'LOW', 'ALL', '0', '0', 1761000000000000103, 1761100000000000001, '内置数据分析Skill'
),
(
    1769200000000000002, 'executive-briefing', '管理层汇报简报技能',
    '将复杂分析过程提炼为结论先行、风险清晰、行动项可落地的企业简报格式。',
    '当需要将分析或调研结果输出给管理层审阅时使用。',
    '# 管理层简报技能\n按「核心结论 → 关键数据支撑 → 风险与阻塞 → 建议行动项（含责任与周期）」四段式输出。',
    '1.0.0', 'LOW', 'ALL', '0', '0', 1761000000000000103, 1761100000000000001, '内置汇报Skill'
);

INSERT IGNORE INTO ma_agent_binding (id, agent_id, bind_type, target_id, create_dept, create_by) VALUES
(1769300000000000001, 1769100000000000001, 'SKILL', 1769200000000000001, 1761000000000000103, 1761100000000000001),
(1769300000000000002, 1769100000000000001, 'SKILL', 1769200000000000002, 1761000000000000103, 1761100000000000001),
(1769300000000000003, 1769100000000000001, 'SUBAGENT', 1769100000000000002, 1761000000000000103, 1761100000000000001),
(1769300000000000004, 1769100000000000002, 'SKILL', 1769200000000000002, 1761000000000000103, 1761100000000000001);

SET FOREIGN_KEY_CHECKS = 1;

-- 2026-12-21 个人长期记忆 Phase 1 + Phase 2

CREATE TABLE IF NOT EXISTS ma_user_memory (
  id                BIGINT        NOT NULL COMMENT '主键ID',
  user_id           BIGINT        NOT NULL COMMENT '所属员工ID（强隔离）',
  dept_id           BIGINT        DEFAULT NULL COMMENT '所属部门ID（审计）',
  category          VARCHAR(32)   NOT NULL DEFAULT 'FACT' COMMENT '分类: PROFILE/PREFERENCE/PROJECT/RULE/FACT',
  tier              VARCHAR(16)   NOT NULL DEFAULT 'CORE' COMMENT '层级: CORE(常驻)/ARCHIVAL(归档按需检索)',
  content           VARCHAR(1000) NOT NULL COMMENT '原子记忆内容',
  keywords          VARCHAR(512)  DEFAULT '' COMMENT '检索关键词（空格/逗号分隔）',
  confidence        DECIMAL(3,2)  NOT NULL DEFAULT 1.00 COMMENT '置信度 0.00~1.00',
  source_type       VARCHAR(32)   NOT NULL DEFAULT 'MANUAL' COMMENT '来源: MANUAL/AGENT_TOOL/AUTO_EXTRACT',
  source_session_id BIGINT        DEFAULT NULL COMMENT '来源会话ID',
  pinned            CHAR(1)       NOT NULL DEFAULT '0' COMMENT '是否置顶(0否 1是，置顶优先进入CORE)',
  hit_count         INT           NOT NULL DEFAULT 0 COMMENT '命中/召回次数',
  last_used_time    DATETIME      DEFAULT NULL COMMENT '最近使用时间',
  status            CHAR(1)       NOT NULL DEFAULT '0' COMMENT '状态(0启用 1停用)',
  del_flag          CHAR(1)       NOT NULL DEFAULT '0' COMMENT '逻辑删除(0正常 1删除)',
  create_dept       BIGINT        DEFAULT NULL,
  create_by         BIGINT        DEFAULT NULL,
  create_time       DATETIME      DEFAULT CURRENT_TIMESTAMP,
  update_by         BIGINT        DEFAULT NULL,
  update_time       DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_ma_um_user_tier (user_id, del_flag, status, tier, pinned),
  KEY idx_ma_um_user_cat (user_id, del_flag, category),
  KEY idx_ma_um_user_updated (user_id, del_flag, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工个人长期记忆表';

CREATE TABLE IF NOT EXISTS ma_user_memory_setting (
  user_id               BIGINT   NOT NULL COMMENT '员工ID',
  memory_enabled        CHAR(1)  NOT NULL DEFAULT '1' COMMENT '总开关(1开启 0关闭，默认1)',
  auto_extract_enabled  CHAR(1)  NOT NULL DEFAULT '1' COMMENT '对话后自动学习开关(1开启 0关闭，默认1)',
  max_core_items        INT      NOT NULL DEFAULT 25 COMMENT '核心常驻记忆最大注入条数',
  create_time           DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time           DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工个人记忆开关与配额配置';

CREATE TABLE IF NOT EXISTS ma_user_memory_audit (
  id                BIGINT        NOT NULL COMMENT '主键ID',
  user_id           BIGINT        NOT NULL COMMENT '所属员工ID',
  memory_id         BIGINT        DEFAULT NULL COMMENT '关联记忆ID',
  action            VARCHAR(16)   NOT NULL COMMENT '动作: ADD/UPDATE/DELETE/ROLLBACK',
  source_type       VARCHAR(32)   NOT NULL DEFAULT 'MANUAL' COMMENT '来源: MANUAL/AGENT_TOOL/AUTO_EXTRACT/ROLLBACK',
  source_session_id BIGINT        DEFAULT NULL COMMENT '关联会话ID',
  before_content    VARCHAR(1000) DEFAULT NULL COMMENT '变更前内容',
  after_content     VARCHAR(1000) DEFAULT NULL COMMENT '变更后内容',
  before_category   VARCHAR(32)   DEFAULT NULL,
  after_category    VARCHAR(32)   DEFAULT NULL,
  before_tier       VARCHAR(16)   DEFAULT NULL,
  after_tier        VARCHAR(16)   DEFAULT NULL,
  reason            VARCHAR(500)  DEFAULT NULL COMMENT '变更说明',
  create_time       DATETIME      DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_ma_uma_user_time (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工个人记忆变更审计日志';

ALTER TABLE ma_session ADD COLUMN incognito CHAR(1) NOT NULL DEFAULT '0' COMMENT '无痕会话(0否 1是，不读取也不写入个人记忆)';

-- 2026-12-21：注册权限隔离与后台运营大盘
-- 开启注册，并为新注册用户提供独立工作台的最小权限。
UPDATE sys_config SET config_value = 'true' WHERE config_key = 'sys.account.registerUser';

UPDATE sys_menu SET visible = '1' WHERE menu_id = 1769000000000000010;

INSERT IGNORE INTO sys_role (role_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_by, create_time, remark)
VALUES (1769000000000000100, '普通用户', 'workspace_user', 10, '5', 1, 1, '0', '0', 1, NOW(), '默认注册用户角色，仅可访问 AI 工作台');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id) VALUES
(1769000000000000100, 1769000000000000010),
(1769000000000000100, 1769000000000000011);

-- 2026-12-21 管理员历史会话管理菜单（挂载于「会话与数据」下，仅管理员可见与访问，不授予普通用户 workspace_user）
INSERT IGNORE INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES
(1769000000000000060, '历史会话管理', 1769000000000000002, 1, 'session', 'multiAgent/session/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:session:list', 'message', 1761100000000000001, NOW(), '管理员查看与搜索全员历史会话'),
(1769000000000000061, '会话详情查询', 1769000000000000060, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:session:query', '#', 1761100000000000001, NOW(), ''),
(1769000000000000062, '会话删除', 1769000000000000060, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:session:remove', '#', 1761100000000000001, NOW(), '');
-- <<< END multi_agent_mysql.sql

-- >>> BEGIN 20261222_usage_stats_and_web_fetch.sql
-- 2026-12-22 联网工具精细管控、模型单价与 Token 消耗统计表（幂等脚本）

-- 1. ma_skill 新增联网抓取工具授权开关 allow_web_fetch
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ma_skill' AND COLUMN_NAME = 'allow_web_fetch'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE ma_skill ADD COLUMN allow_web_fetch CHAR(1) NOT NULL DEFAULT ''0'' COMMENT ''是否允许使用内置联网抓取 web_fetch（1是 0否）'' AFTER has_scripts',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 已有联网搜索类技能默认开启 web_fetch
UPDATE ma_skill SET allow_web_fetch = '1'
WHERE allow_web_fetch = '0' AND (skill_key LIKE '%web-search%' OR skill_key LIKE '%web_search%');

-- 2. ma_model 新增百万 Token 计费单价字段（元 / 1M Tokens）
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ma_model' AND COLUMN_NAME = 'input_price_per_million'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE ma_model
     ADD COLUMN input_price_per_million DECIMAL(12, 4) NOT NULL DEFAULT 0.0000 COMMENT ''输入Token单价（元/百万Token）'' AFTER context_window,
     ADD COLUMN output_price_per_million DECIMAL(12, 4) NOT NULL DEFAULT 0.0000 COMMENT ''输出Token单价（元/百万Token）'' AFTER input_price_per_million,
     ADD COLUMN cache_read_price_per_million DECIMAL(12, 4) NOT NULL DEFAULT 0.0000 COMMENT ''缓存读取Token单价（元/百万Token）'' AFTER output_price_per_million,
     ADD COLUMN currency VARCHAR(16) NOT NULL DEFAULT ''CNY'' COMMENT ''计费币种'' AFTER cache_read_price_per_million',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. 新建 AI 对话 Token 消耗与成本明细表 ma_usage_log
CREATE TABLE IF NOT EXISTS ma_usage_log (
  id BIGINT NOT NULL COMMENT '主键ID',
  usage_date DATE NOT NULL COMMENT '统计日期（yyyy-MM-dd）',
  session_id BIGINT NOT NULL COMMENT '会话ID（ma_session.id）',
  message_id BIGINT NOT NULL COMMENT '助手消息ID（ma_message.id，唯一防重）',
  trace_id VARCHAR(64) DEFAULT NULL COMMENT '执行链路ID',
  user_id BIGINT NOT NULL COMMENT '所属员工ID',
  dept_id BIGINT DEFAULT NULL COMMENT '所属部门ID快照（无部门为NULL）',
  main_agent_id BIGINT DEFAULT NULL COMMENT '主脑Agent ID',
  model_code VARCHAR(100) NOT NULL DEFAULT '' COMMENT '实际调用模型编码',
  model_name VARCHAR(100) NOT NULL DEFAULT '' COMMENT '模型显示名称快照',
  prompt_tokens BIGINT NOT NULL DEFAULT 0 COMMENT '输入Token数',
  completion_tokens BIGINT NOT NULL DEFAULT 0 COMMENT '输出Token数',
  cache_read_tokens BIGINT NOT NULL DEFAULT 0 COMMENT '缓存命中读取Token数',
  total_tokens BIGINT NOT NULL DEFAULT 0 COMMENT '总Token数（prompt+completion）',
  step_count INT NOT NULL DEFAULT 0 COMMENT '模型调用步数',
  cost_ms BIGINT NOT NULL DEFAULT 0 COMMENT '执行耗时（毫秒）',
  input_unit_price DECIMAL(12, 4) NOT NULL DEFAULT 0.0000 COMMENT '当时输入单价（元/百万Token）',
  output_unit_price DECIMAL(12, 4) NOT NULL DEFAULT 0.0000 COMMENT '当时输出单价（元/百万Token）',
  cache_unit_price DECIMAL(12, 4) NOT NULL DEFAULT 0.0000 COMMENT '当时缓存单价（元/百万Token）',
  estimated_cost DECIMAL(14, 6) NOT NULL DEFAULT 0.000000 COMMENT '估算成本（元）',
  status VARCHAR(16) NOT NULL DEFAULT 'DONE' COMMENT '轮次终态: DONE/FAILED/CANCELLED',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ma_usage_message (message_id),
  KEY idx_ma_usage_date_dept (usage_date, dept_id),
  KEY idx_ma_usage_date_user (usage_date, user_id),
  KEY idx_ma_usage_date_model (usage_date, model_code),
  KEY idx_ma_usage_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 对话 Token 消耗与成本明细表';

-- 4. 幂等回填历史已完成助手消息到 ma_usage_log（关联真实调用模型与部门快照）
INSERT IGNORE INTO ma_usage_log (
  id, usage_date, session_id, message_id, trace_id, user_id, dept_id, main_agent_id,
  model_code, model_name, prompt_tokens, completion_tokens, cache_read_tokens, total_tokens,
  step_count, cost_ms, input_unit_price, output_unit_price, cache_unit_price, estimated_cost,
  status, create_time
)
SELECT
  m.id AS id,
  DATE(COALESCE(m.create_time, NOW())) AS usage_date,
  m.session_id,
  m.id AS message_id,
  m.trace_id,
  m.user_id,
  COALESCE(s.dept_id, u.dept_id) AS dept_id,
  s.main_agent_id,
  COALESCE(
    NULLIF(SUBSTRING_INDEX(t.target_name, ' · Step', 1), ''),
    NULLIF(a.model_name, ''),
    'unknown'
  ) AS model_code,
  COALESCE(
    NULLIF(mdl.model_name, ''),
    NULLIF(SUBSTRING_INDEX(t.target_name, ' · Step', 1), ''),
    NULLIF(a.model_name, ''),
    '未知模型'
  ) AS model_name,
  COALESCE(m.prompt_tokens, 0) AS prompt_tokens,
  COALESCE(m.completion_tokens, 0) AS completion_tokens,
  COALESCE(m.cache_read_tokens, 0) AS cache_read_tokens,
  COALESCE(m.prompt_tokens, 0) + COALESCE(m.completion_tokens, 0) AS total_tokens,
  COALESCE(m.step_count, 0) AS step_count,
  COALESCE(m.cost_ms, 0) AS cost_ms,
  COALESCE(mdl.input_price_per_million, 0.0000) AS input_unit_price,
  COALESCE(mdl.output_price_per_million, 0.0000) AS output_unit_price,
  COALESCE(mdl.cache_read_price_per_million, 0.0000) AS cache_unit_price,
  ROUND(
    (
      GREATEST(0, COALESCE(m.prompt_tokens, 0) - COALESCE(m.cache_read_tokens, 0)) * COALESCE(mdl.input_price_per_million, 0)
      + COALESCE(m.cache_read_tokens, 0) * COALESCE(mdl.cache_read_price_per_million, 0)
      + COALESCE(m.completion_tokens, 0) * COALESCE(mdl.output_price_per_million, 0)
    ) / 1000000.0,
    6
  ) AS estimated_cost,
  COALESCE(m.status, 'DONE') AS status,
  COALESCE(m.create_time, NOW()) AS create_time
FROM ma_message m
JOIN ma_session s ON s.id = m.session_id AND s.del_flag = '0'
LEFT JOIN sys_user u ON u.user_id = m.user_id
LEFT JOIN ma_agent a ON a.id = s.main_agent_id
LEFT JOIN (
  SELECT message_id, MIN(target_name) AS target_name
  FROM ma_execution_trace
  WHERE span_type = 'MODEL' AND message_id IS NOT NULL
  GROUP BY message_id
) t ON t.message_id = m.id
LEFT JOIN ma_model mdl
  ON mdl.del_flag = '0'
  AND mdl.model_code = COALESCE(NULLIF(SUBSTRING_INDEX(t.target_name, ' · Step', 1), ''), NULLIF(a.model_name, ''))
WHERE m.role = 'ASSISTANT'
  AND m.status IN ('DONE', 'FAILED', 'CANCELLED');

-- 5. 在「会话与数据」菜单下挂载「Token消耗统计」菜单（仅管理员角色可见）
SET @parent_menu_id := COALESCE(
  (SELECT menu_id FROM sys_menu WHERE menu_name = '会话与数据' AND menu_type = 'M' LIMIT 1),
  1769000000000000001
);

INSERT IGNORE INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES
(1769000000000000070, 'Token消耗统计', @parent_menu_id, 2, 'usage', 'multiAgent/usage/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:usage:list', 'chart', 1761100000000000001, NOW(), '按部门、用户、模型查看 Token 消耗与估算成本统计'),
(1769000000000000071, '用量统计查询', 1769000000000000070, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:usage:query', '#', 1761100000000000001, NOW(), ''),
(1769000000000000072, '用量统计导出', 1769000000000000070, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:usage:export', '#', 1761100000000000001, NOW(), '');
-- <<< END 20261222_usage_stats_and_web_fetch.sql

-- >>> BEGIN 20261222_share_feedback_version.sql
-- 2026-12-22 会话企业内只读分享、回答反馈 Badcase 闭环、Agent/Skill 版本快照与回滚（幂等脚本）

-- 1. 企业内会话只读分享表
CREATE TABLE IF NOT EXISTS ma_session_share (
  id BIGINT NOT NULL COMMENT '主键ID',
  share_token VARCHAR(64) NOT NULL COMMENT '唯一分享令牌',
  session_id BIGINT NOT NULL COMMENT '会话ID（ma_session.id）',
  owner_user_id BIGINT NOT NULL COMMENT '分享人ID',
  title VARCHAR(255) NOT NULL DEFAULT '' COMMENT '分享标题快照',
  expire_time DATETIME DEFAULT NULL COMMENT '过期时间（NULL表示长期有效）',
  revoked CHAR(1) NOT NULL DEFAULT '0' COMMENT '是否已撤销（0否 1是）',
  view_count INT NOT NULL DEFAULT 0 COMMENT '累计访问次数',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ma_share_token (share_token),
  KEY idx_ma_share_session (session_id, owner_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='企业内会话只读分享表';

-- 2. AI 回答评价与 Badcase 反馈表
CREATE TABLE IF NOT EXISTS ma_message_feedback (
  id BIGINT NOT NULL COMMENT '主键ID',
  session_id BIGINT NOT NULL COMMENT '会话ID',
  message_id BIGINT NOT NULL COMMENT '助手消息ID',
  user_id BIGINT NOT NULL COMMENT '评价人ID',
  dept_id BIGINT DEFAULT NULL COMMENT '评价人部门ID快照',
  rating VARCHAR(16) NOT NULL COMMENT '评价类型: UP=点赞 / DOWN=点踩',
  reason_tags VARCHAR(255) DEFAULT '' COMMENT '点踩原因标签（逗号分隔）',
  comment VARCHAR(1000) DEFAULT '' COMMENT '补充说明',
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT '处理状态: OPEN / RESOLVED / IGNORED',
  handle_note VARCHAR(500) DEFAULT '' COMMENT '管理员处理备注',
  handled_by BIGINT DEFAULT NULL COMMENT '处理人ID',
  handled_time DATETIME DEFAULT NULL COMMENT '处理时间',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ma_feedback_msg_user (message_id, user_id),
  KEY idx_ma_feedback_rating_time (rating, create_time),
  KEY idx_ma_feedback_status (status, create_time),
  KEY idx_ma_feedback_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 回答评价与 Badcase 反馈表';

-- 3. Agent 与 Skill 配置版本快照表
CREATE TABLE IF NOT EXISTS ma_resource_version (
  id BIGINT NOT NULL COMMENT '主键ID',
  resource_type VARCHAR(16) NOT NULL COMMENT '资源类型: AGENT / SKILL',
  resource_id BIGINT NOT NULL COMMENT '资源ID',
  version_no INT NOT NULL COMMENT '递增版本号',
  version_label VARCHAR(64) DEFAULT '' COMMENT '版本标签',
  snapshot_json LONGTEXT NOT NULL COMMENT '配置快照JSON',
  change_summary VARCHAR(255) DEFAULT '' COMMENT '变更说明',
  create_by BIGINT DEFAULT NULL COMMENT '操作人ID',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_ma_res_ver (resource_type, resource_id, version_no),
  KEY idx_ma_res_ver_lookup (resource_type, resource_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent 与 Skill 配置版本快照表';

-- 4. 在「会话与数据」下挂载「用户反馈与Badcase」菜单（仅管理员可见）
SET @parent_menu_id := COALESCE(
  (SELECT menu_id FROM sys_menu WHERE menu_name = '会话与数据' AND menu_type = 'M' LIMIT 1),
  1769000000000000001
);

INSERT IGNORE INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES
(1769000000000000080, '用户反馈', @parent_menu_id, 3, 'feedback', 'multiAgent/feedback/index', '', 'N', 'Y', 'C', '0', '0', 'multiAgent:feedback:list', 'star', 1761100000000000001, NOW(), '查看并处理员工点赞点踩与 Badcase 反馈'),
(1769000000000000081, '反馈列表查询', 1769000000000000080, 1, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:feedback:query', '#', 1761100000000000001, NOW(), ''),
(1769000000000000082, '反馈状态处理', 1769000000000000080, 2, '#', '', '', 'N', 'Y', 'F', '0', '0', 'multiAgent:feedback:edit', '#', 1761100000000000001, NOW(), '');
-- <<< END 20261222_share_feedback_version.sql

-- >>> BEGIN 20261223_usage_source_and_hardening.sql
-- 2026-12-23 用量统计支持多来源（对话 / 子Agent / 压缩 / 记忆抽取）与明细扩展（幂等脚本）

-- 1. ma_usage_log 新增 usage_type（用量来源）与 source_code（来源标识，如子 Agent 编码）
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ma_usage_log' AND COLUMN_NAME = 'usage_type'
);
SET @sql := IF(@col_exists = 0,
  'ALTER TABLE ma_usage_log
     ADD COLUMN usage_type VARCHAR(24) NOT NULL DEFAULT ''CHAT'' COMMENT ''用量来源: CHAT/SUBAGENT/COMPACT/MEMORY_EXTRACT'' AFTER main_agent_id,
     ADD COLUMN source_code VARCHAR(100) DEFAULT NULL COMMENT ''来源标识（子Agent编码/压缩类型等）'' AFTER usage_type',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. 允许 message_id 为空（手动压缩等不绑定单条助手消息的调用可为空）
ALTER TABLE ma_usage_log
  MODIFY COLUMN message_id BIGINT DEFAULT NULL COMMENT '关联助手消息ID（对话/子Agent关联，压缩/记忆抽取可空）';

-- 3. 移除 message_id 唯一约束（允许一轮对话记录主 Agent + 子 Agent + 自动压缩等多条明细）
SET @uk_exists := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ma_usage_log' AND INDEX_NAME = 'uk_ma_usage_message'
);
SET @sql := IF(@uk_exists > 0,
  'ALTER TABLE ma_usage_log DROP INDEX uk_ma_usage_message',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx_msg := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ma_usage_log' AND INDEX_NAME = 'idx_ma_usage_message'
);
SET @sql := IF(@idx_msg = 0,
  'ALTER TABLE ma_usage_log ADD KEY idx_ma_usage_message (message_id)',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx_type := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ma_usage_log' AND INDEX_NAME = 'idx_ma_usage_type'
);
SET @sql := IF(@idx_type = 0,
  'ALTER TABLE ma_usage_log ADD KEY idx_ma_usage_type (usage_date, usage_type)',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- <<< END 20261223_usage_source_and_hardening.sql

-- >>> BEGIN 20261225_default_main_and_open_publish.sql
CREATE TABLE IF NOT EXISTS ma_default_main_agent (
    id BIGINT NOT NULL PRIMARY KEY,
    target_type VARCHAR(16) NOT NULL,
    target_id BIGINT NOT NULL DEFAULT 0,
    agent_id BIGINT NOT NULL,
    priority INT NOT NULL DEFAULT 100,
    remark VARCHAR(255) DEFAULT NULL,
    create_dept BIGINT DEFAULT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_ma_default_main_target (target_type, target_id),
    KEY idx_ma_default_main_agent (agent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ma_agent_publish (
    id BIGINT NOT NULL PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    enabled CHAR(1) NOT NULL DEFAULT '0',
    protocols VARCHAR(128) NOT NULL DEFAULT 'A2A,HTTP_SSE,MCP',
    api_key_hash VARCHAR(128) DEFAULT NULL,
    api_key_prefix VARCHAR(32) DEFAULT NULL,
    api_key_enc VARCHAR(512) DEFAULT NULL,
    run_as_user_id BIGINT DEFAULT NULL,
    rate_limit_rpm INT NOT NULL DEFAULT 60,
    expire_time DATETIME DEFAULT NULL,
    remark VARCHAR(255) DEFAULT NULL,
    create_dept BIGINT DEFAULT NULL,
    create_by BIGINT DEFAULT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by BIGINT DEFAULT NULL,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_ma_agent_publish_agent (agent_id),
    KEY idx_ma_agent_publish_hash (api_key_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- <<< END 20261225_default_main_and_open_publish.sql

SET FOREIGN_KEY_CHECKS = 1;
