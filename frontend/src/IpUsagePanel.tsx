import { useEffect, useState } from 'react'
import { Alert, Button, Card, Input, Space, Table, Tag, Typography } from 'antd'
import { api } from './api'
import type { IpUsageReport } from './types'

export default function IpUsagePanel({ start, end, tokenId, refresh }: { start: string; end: string; tokenId?: number; refresh: number }) {
  const [ip, setIp] = useState('')
  const [input, setInput] = useState('')
  const [page, setPage] = useState(1)
  const [report, setReport] = useState<IpUsageReport>()
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  useEffect(() => { setPage(1) }, [start, end, tokenId, ip])
  useEffect(() => {
    let active = true
    setReport(undefined); setError('')
    if (!start || !end || start > end) return
    const params = new URLSearchParams({ start, end, page: String(page), pageSize: '10' })
    if (tokenId !== undefined) params.set('tokenId', String(tokenId))
    if (ip) params.set('ip', ip)
    setLoading(true)
    api<IpUsageReport>(`/api/admin/usage/ips?${params}`)
      .then(value => { if (active) setReport(value) })
      .catch(e => { if (active) setError((e as Error).message) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false }
  }, [start, end, tokenId, ip, page, refresh])
  const filter = (value: string) => { setIp(value.trim()); setInput(value.trim()); setPage(1) }
  return <Card title="来源 IP 调用统计">
    <Space wrap style={{ marginBottom: 12 }}>
      <Input.Search aria-label="筛选来源 IP" placeholder="例如：192.168.1.10（留空查看全部）" style={{ width: 330, maxWidth: '100%' }} value={input} onChange={e => setInput(e.target.value)} onSearch={filter} enterButton="查询" />
      {ip && <Button onClick={() => filter('')}>清除 IP 筛选</Button>}
      <Tag>{tokenId === undefined ? '全部 Token' : `Token #${tokenId}`}</Tag>
    </Space>
    <Typography.Paragraph type="secondary">使用上方日期范围。IP 统计从本次升级后开始；失败包含白名单拒绝，不重复计数。多个调用方共用出口时会显示同一个 IP。</Typography.Paragraph>
    {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
    {report && <Space wrap style={{ marginBottom: 12 }}>
      <Tag>来源 IP：{report.summary.ipCount}</Tag><Tag>调用：{report.summary.total}</Tag>
      <Tag color="success">成功：{report.summary.success}</Tag><Tag color="error">失败：{report.summary.failure}</Tag>
      <Tag color="warning">其中白名单拒绝：{report.summary.denied}</Tag>
    </Space>}
    <Table rowKey="ip" loading={loading} dataSource={report?.ips || []} scroll={{ x: 800 }}
      pagination={{ current: page, pageSize: 10, total: report?.summary.ipCount || 0, onChange: setPage, showSizeChanger: false }}
      columns={[
        { title: '来源 IP', dataIndex: 'ip', render: (value: string) => <Button type="link" style={{ padding: 0 }} onClick={() => filter(value)}>{value}</Button> },
        { title: '调用', dataIndex: 'total' }, { title: '成功', dataIndex: 'success' }, { title: '失败', dataIndex: 'failure' },
        { title: '白名单拒绝', dataIndex: 'denied' },
        { title: '最后调用（北京时间）', dataIndex: 'lastCalledAt', render: (value: string) => new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' }) },
      ]} locale={{ emptyText: '此范围内暂无来源 IP 记录' }} />
    {ip && report && <details className="usage-details" open><summary>此 IP 的每日调用量</summary>
      <Table size="small" rowKey="date" dataSource={report.daily} pagination={{ pageSize: 7, showSizeChanger: false }} columns={[
        { title: '日期', dataIndex: 'date' }, { title: '成功', dataIndex: 'success' }, { title: '失败', dataIndex: 'failure' }, { title: '其中白名单拒绝', dataIndex: 'denied' },
      ]} />
    </details>}
  </Card>
}
