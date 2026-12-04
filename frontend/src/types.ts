export interface User {
  username: string
  mustChangePassword: boolean
}

export type MySqlSslMode = 'DISABLED' | 'REQUIRED' | 'VERIFY_CA' | 'VERIFY_IDENTITY'

export interface ProxyConfig {
  id: number
  name: string
  dbType: string
  oracleConnectionMode?: 'SERVICE_NAME' | 'SID' | null
  mysqlSslMode?: MySqlSslMode | null
  host: string
  port: number
  database: string
  schema?: string
  username: string
  hasPassword: boolean
  maxRows: number
  queryTimeoutSeconds: number
  status: 'DRAFT' | 'TESTED' | 'PUBLISHED'
  configVersion: number
  testedVersion?: number
  lastTestMessage?: string
  lastTestAt?: string
  tokenCount: number
  createdAt: string
  updatedAt: string
}

export interface TokenResult {
  id: number
  remark: string
  token: string
  proxy: ProxyConfig
}

export interface TokenInfo {
  id: number
  proxyId: number
  remark: string
  createdAt: string
  updatedAt: string
  usage?: TokenUsage['usage']
  allowedIps: string[]
}

export interface UsageCounts { total: number; success: number; failure: number }
export interface TokenUsage {
  tokenId: number
  proxyId: number
  proxyName: string
  remark: string
  deleted: boolean
  usage: UsageCounts & { today: number; lastCalledAt?: string | null }
  period: UsageCounts
}
export interface UsageReport {
  start: string
  end: string
  timezone: string
  summary: UsageCounts
  daily: { date: string; success: number; failure: number }[]
  tokens: TokenUsage[]
}

export interface IpUsageReport {
  start: string
  end: string
  summary: UsageCounts & { denied: number; ipCount: number }
  ips: (UsageCounts & { ip: string; denied: number; lastCalledAt: string })[]
  daily: { date: string; success: number; failure: number; denied: number }[]
  page: number
  pageSize: number
}

export interface ProxyFormValue {
  name: string
  dbType: string
  oracleConnectionMode?: 'SERVICE_NAME' | 'SID' | null
  mysqlSslMode?: MySqlSslMode | null
  host: string
  port: number
  database: string
  schema?: string
  username: string
  password?: string
  maxRows: number
  queryTimeoutSeconds: number
}
