/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** 站点标题，index.html 与页面标题使用 */
  readonly VITE_APP_TITLE: string
  /** 环境标识，展示在页面副标题 */
  readonly VITE_ENV_LABEL: string
  /** 接口请求前缀，默认 /api */
  readonly VITE_API_BASE_URL: string
  /** 开发/测试模式下 Vite 代理的后端地址 */
  readonly VITE_PROXY_TARGET: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
