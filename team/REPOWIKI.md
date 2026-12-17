# 项目知识（REPOWIKI）

## 现状
- 工作区: C:/Users/Administrator/Desktop/approval-center
- 已有资产: docs/审批中心系统需求规格说明书.md（782 行，V1.0）、同名 docx、tools/md2docx.py（Markdown 转 Word 生成器）
- 业务代码: 无（全新项目）

## 环境事实
- JDK 1.8.0_503 / javac 1.8.0_202 / Maven 3.8.9
- Node 22.14.0 / npm 10.9.2 / pnpm 12.23.0
- Docker 29.1.3 可用；本机无 MySQL 客户端
- **无外网**：curl 到 maven central 与 npm registry 均返回 000
- ~/.m2 本地库 33 个顶层 group，含 spring-boot 2.7.18、mybatis-plus、h2 1.4.195、mysql-connector-java、hutool；**无 jjwt**
- npm 全局缓存 2.8G，含 vue 与 element-ui 条目

## 约定
- 构建一律 offline：mvn -o；npm 若不可离线安装则退化为静态产物直出
- 中文注释与中文交互文案
