-- REQ-004 · PoC-02 只读元数据验证 SQL 清单
-- 适用范围：原生 PostgreSQL（11+）与 GaussDB / openGauss / 华为 DWS
-- 安全约束：全部为只读 SELECT，无 DDL/DML；默认带 LIMIT 100；请先将 :'schema_name' 替换为目标测试 Schema 字面量（如 'public'）。
-- 注意：为规避 PoC-02 在 openGauss 上读取原生数组曾出现的 SQLSTATE 57P01，所有数组/向量列均显式 ::text。

-- ============================================================================
-- 1. 版本、数据库、当前用户与搜索路径（两库通用）
-- ============================================================================
SELECT
    version()              AS server_version,
    current_database()     AS db_name,
    current_user           AS session_user_name,
    current_schemas(false) AS search_path_schemas;

-- ============================================================================
-- 2. 例程清单与重载/参数模式基础检查（PostgreSQL 11+ 通用）
--    若为 GaussDB / openGauss / DWS，改用第 3 节以同时读取 propackageid。
-- ============================================================================
SELECT
    p.oid                                           AS proc_oid,
    n.nspname                                       AS schema_name,
    p.proname                                       AS routine_name,
    p.prokind::text                                 AS prokind,          -- f=函数, p=过程, a=聚合, w=窗口
    l.lanname                                       AS language_name,
    p.proargtypes::text                             AS input_type_oids,  -- 仅用于核对，不作跨环境键
    p.proallargtypes::text                          AS all_arg_type_oids,
    p.proargmodes::text                             AS arg_modes,        -- i/o/b(INOUT)/v(VARIADIC)/t(TABLE)
    p.proargnames::text                             AS arg_names,
    pg_catalog.pg_get_function_identity_arguments(p.oid) AS identity_args,
    pg_catalog.pg_get_function_arguments(p.oid)     AS full_args,
    CASE WHEN p.prokind = 'f' THEN pg_catalog.pg_get_function_result(p.oid) END AS return_type,
    d.description                                   AS routine_comment
FROM pg_catalog.pg_proc p
JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
JOIN pg_catalog.pg_language l  ON l.oid = p.prolang
LEFT JOIN pg_catalog.pg_description d ON d.objoid = p.oid AND d.objsubid = 0
WHERE n.nspname = 'public' -- 替换为目标测试 Schema
  AND p.prokind IN ('f', 'p')
ORDER BY p.proname, p.prokind, identity_args
LIMIT 100;

-- ============================================================================
-- 3. GaussDB / openGauss / 华为 DWS 专用：包内例程、prokind 与重载
--    若目标库不存在 gs_package 表，删除 LEFT JOIN gs_package 并保留 propackageid。
-- ============================================================================
SELECT
    p.oid                                           AS proc_oid,
    n.nspname                                       AS schema_name,
    p.propackageid                                  AS package_oid,
    pk.pkgname                                      AS package_name,
    p.proname                                       AS routine_name,
    p.prokind::text                                 AS prokind,
    l.lanname                                       AS language_name,
    p.proargtypes::text                             AS input_type_oids,
    p.proallargtypes::text                          AS all_arg_type_oids,
    p.proargmodes::text                             AS arg_modes,
    pg_catalog.pg_get_function_identity_arguments(p.oid) AS identity_args,
    d.description                                   AS routine_comment
FROM pg_catalog.pg_proc p
JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
JOIN pg_catalog.pg_language l  ON l.oid = p.prolang
LEFT JOIN pg_catalog.gs_package pk ON pk.oid = p.propackageid
LEFT JOIN pg_catalog.pg_description d ON d.objoid = p.oid AND d.objsubid = 0
WHERE n.nspname = 'public' -- 替换为目标测试 Schema
  AND p.prokind IN ('f', 'p')
ORDER BY COALESCE(pk.pkgname, ''), p.proname, p.prokind, identity_args
LIMIT 100;

-- ============================================================================
-- 4. 候选跨环境对象键唯一性检查（不依赖 OID）
--    目标：验证 (schema, package, prokind, proname, identity_args) 是否出现重复。
--    预期：返回 0 行。PG 下删除 package_name 字段（固定 ''）。
-- ============================================================================
WITH routines AS (
    SELECT
        n.nspname AS schema_name,
        p.prokind::text AS prokind,
        p.proname AS routine_name,
        pg_catalog.pg_get_function_identity_arguments(p.oid) AS identity_args
    FROM pg_catalog.pg_proc p
    JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public' -- 替换为目标测试 Schema
      AND p.prokind IN ('f', 'p')
)
SELECT
    schema_name,
    prokind,
    routine_name,
    identity_args,
    COUNT(*) AS dup_count
FROM routines
GROUP BY schema_name, prokind, routine_name, identity_args
HAVING COUNT(*) > 1
ORDER BY dup_count DESC
LIMIT 50;

-- ============================================================================
-- 5. 参数类型 Schema 限定检查（排查自定义类型/同名不同 Schema 类型冲突）
--    检查 pg_get_function_identity_arguments 受 search_path 影响时是否省略了类型 Schema。
-- ============================================================================
SELECT
    p.proname AS routine_name,
    p.prokind::text AS prokind,
    t_ns.nspname AS arg_type_schema,
    t.typname AS arg_type_name,
    pg_catalog.format_type(t.oid, NULL) AS formatted_type,
    pg_catalog.pg_get_function_identity_arguments(p.oid) AS identity_args
FROM pg_catalog.pg_proc p
JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
JOIN pg_catalog.pg_type t ON t.oid = ANY(p.proargtypes)
JOIN pg_catalog.pg_namespace t_ns ON t_ns.oid = t.typnamespace
WHERE n.nspname = 'public' -- 替换为目标测试 Schema
  AND p.prokind IN ('f', 'p')
  AND t_ns.nspname <> 'pg_catalog'
ORDER BY p.proname, t_ns.nspname, t.typname
LIMIT 100;

-- ============================================================================
-- 6. DDL 完整性抽样检查（核对 pg_get_functiondef 返回格式与长度）
--    背景：GaussDBProcedure.java:121 对返回值做了 substring(4, len - 2)。
--    实测已确认 GaussDB / openGauss / DWS 的 pg_get_functiondef(oid) 返回 record，
--    直接套 length() 会报 42883: function length(record) does not exist；需使用 6b。
-- ============================================================================

-- 6a. 原生 PostgreSQL（pg_get_functiondef 返回 text）
SELECT
    p.oid AS proc_oid,
    p.proname AS routine_name,
    p.prokind::text AS prokind,
    length(pg_catalog.pg_get_functiondef(p.oid)) AS def_length,
    left(pg_catalog.pg_get_functiondef(p.oid), 60) AS def_head,
    right(pg_catalog.pg_get_functiondef(p.oid), 40) AS def_tail
FROM pg_catalog.pg_proc p
JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public' -- 替换为目标测试 Schema
  AND p.prokind IN ('f', 'p')
ORDER BY p.proname
LIMIT 20;

-- 6b. GaussDB / openGauss / 华为 DWS（pg_get_functiondef 返回 record，显式 ::text 避免 42883）
SELECT
    p.oid AS proc_oid,
    p.proname AS routine_name,
    p.prokind::text AS prokind,
    length(pg_catalog.pg_get_functiondef(p.oid)::text) AS raw_length,
    left(pg_catalog.pg_get_functiondef(p.oid)::text, 80) AS raw_head,
    right(pg_catalog.pg_get_functiondef(p.oid)::text, 40) AS raw_tail
FROM pg_catalog.pg_proc p
JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public' -- 替换为目标测试 Schema
  AND p.prokind IN ('f', 'p')
ORDER BY p.proname
LIMIT 20;

-- ============================================================================
-- 7. 命名分布与前缀统计（评估自动规则口径：按 '_' 分段 + 大小写敏感）
-- ============================================================================
SELECT
    split_part(p.proname, '_', 1) AS seg_1,
    split_part(p.proname, '_', 2) AS seg_2,
    p.prokind::text AS prokind,
    COUNT(*) AS routine_count
FROM pg_catalog.pg_proc p
JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public' -- 替换为目标测试 Schema
  AND p.prokind IN ('f', 'p')
GROUP BY 1, 2, 3
ORDER BY routine_count DESC, seg_1, seg_2
LIMIT 50;
