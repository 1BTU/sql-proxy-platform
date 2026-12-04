import { useEffect, useRef, useState } from 'react'
import { Alert, Button, Card, Input, Select, Space, Spin, Statistic, Table, Tag, Typography } from 'antd'
import { ReloadOutlined } from '@ant-design/icons'
import { api } from './api'
import type { TokenUsage, UsageReport } from './types'
import IpUsagePanel from './IpUsagePanel'

const number = (value: number) => value.toLocaleString()
const today = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date())
const daysAgo = (days: number) => {
  const date = new Date(`${today()}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() - days)
  return date.toISOString().slice(0, 10)
}
export const calledAt = (value?: string | null) => value ? new Date(value).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' }) : '尚未调用'

export default function UsageDashboard({ initialTokenId, revision = 0 }: { initialTokenId?: number; revision?: number }) {
  const [start, setStart] = useState(() => daysAgo(6))
  const [end, setEnd] = useState(today)
  const [tokenId, setTokenId] = useState(initialTokenId)
  const [report, setReport] = useState<UsageReport>()
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [refresh, setRefresh] = useState(0)
  const requestId = useRef(0)
  useEffect(() => {
    const id = ++requestId.current
    if (!start || !end || start > end) { setReport(undefined); setError('请选择有效的起止日期'); setLoading(false); return }
    setLoading(true); setError(''); setReport(undefined)
    const query = new URLSearchParams({ start, end })
    if (tokenId !== undefined) query.set('tokenId', String(tokenId))
    api<UsageReport>(`/api/admin/usage?${query}`).then(data => { if (id === requestId.current) setReport(data) })
      .catch(e => { if (id === requestId.current) setError((e as Error).message) })
      .finally(() => { if (id === requestId.current) setLoading(false) })
    return () => { requestId.current++ }
  }, [start, end, tokenId, refresh, revision])
  const summary = report?.summary
  const max = Math.max(1, ...(report?.daily.map(day => day.success + day.failure) || []))
  const columns = [
    { title: 'Token / 备注', render: (_: unknown, row: TokenUsage) => <><Button type="link" style={{ padding: 0 }} onClick={() => setTokenId(row.tokenId)}>#{row.tokenId} · {row.remark || '无备注'}</Button>{row.deleted && <Tag>已删除</Tag>}</> },
    { title: '代理', dataIndex: 'proxyName' },
    { title: '区间调用', render: (_: unknown, row: TokenUsage) => number(row.period.total) },
    { title: '区间成功 / 失败', render: (_: unknown, row: TokenUsage) => `${number(row.period.success)} / ${number(row.period.failure)}` },
    { title: '今日', render: (_: unknown, row: TokenUsage) => number(row.usage.today) },
    { title: '累计', render: (_: unknown, row: TokenUsage) => number(row.usage.total) },
    { title: '最后调用（北京时间）', render: (_: unknown, row: TokenUsage) => calledAt(row.usage.lastCalledAt) },
  ]
  return <div className="usage-dashboard">
    <div className="usage-toolbar">
      <Space wrap>
        <Select aria-label="快捷日期范围" placeholder="快捷日期范围" style={{ width: 135 }} value={undefined} onChange={(days: number) => { setStart(daysAgo(days - 1)); setEnd(today()) }} options={[{ value: 1, label: '今天' }, { value: 7, label: '最近 7 天' }, { value: 30, label: '最近 30 天' }]} />
        <Input aria-label="开始日期" type="date" value={start} onChange={e => setStart(e.target.value)} style={{ width: 155 }} />
        <span>至</span><Input aria-label="结束日期" type="date" value={end} onChange={e => setEnd(e.target.value)} style={{ width: 155 }} />
        {tokenId !== undefined && <Tag closable={!initialTokenId} onClose={() => setTokenId(undefined)}>Token #{tokenId}</Tag>}
      </Space>
      <Button icon={<ReloadOutlined />} onClick={() => setRefresh(value => value + 1)} loading={loading}>刷新统计</Button>
    </div>
    <Typography.Paragraph type="secondary">按北京时间统计已完成的查询请求，成功认证后每次请求计一次。统计从升级后开始，重新生成 Token 保留累计记录。</Typography.Paragraph>
    {error && <Alert type="error" showIcon message={error} />}
    <Spin spinning={loading}>
      {report && <>
        <div className="usage-cards">
          <Card><Statistic title="区间调用量" value={summary?.total} /></Card>
          <Card><Statistic title="成功" value={summary?.success} valueStyle={{ color: '#23775b' }} /></Card>
          <Card><Statistic title="失败" value={summary?.failure} valueStyle={{ color: '#c7473c' }} /></Card>
          <Card><Statistic title="成功率" value={summary?.total ? (summary.success * 100 / summary.total).toFixed(1) : '—'} suffix={summary?.total ? '%' : ''} /></Card>
        </div>
        <Card title="每日调用趋势" extra={<Space><span className="usage-success">● 成功</span><span className="usage-failure">● 失败</span></Space>}>
          {summary?.total === 0 && <Typography.Paragraph type="secondary">此时间范围内暂无调用。发起查询后点击“刷新统计”。</Typography.Paragraph>}
          <div className="usage-chart" role="img" aria-label={`${report.start} 至 ${report.end} 每日调用量，下方可展开查看具体数值`}>
            {report.daily.map(day => <div className="usage-day" key={day.date} title={`${day.date}：成功 ${day.success}，失败 ${day.failure}`}>
              <span className="usage-day-total">{number(day.success + day.failure)}</span>
              <div className="usage-bar-track"><div className="usage-bar failure" style={{ height: `${day.failure / max * 100}%` }} /><div className="usage-bar success" style={{ height: `${day.success / max * 100}%` }} /></div>
              <span className="usage-date">{day.date.slice(5)}</span>
            </div>)}
          </div>
          <details className="usage-details"><summary>查看每日数值</summary><Table size="small" rowKey="date" dataSource={report.daily} columns={[{ title: '日期', dataIndex: 'date' }, { title: '成功', dataIndex: 'success' }, { title: '失败', dataIndex: 'failure' }]} pagination={{ pageSize: 7, showSizeChanger: false }} /></details>
        </Card>
        <Card title="Token 调用统计" extra={tokenId !== undefined && !initialTokenId ? <Button onClick={() => setTokenId(undefined)}>查看全部 Token</Button> : undefined}>
          <Table rowKey="tokenId" columns={columns} dataSource={report.tokens} scroll={{ x: 1050 }} pagination={{ pageSize: 10, showSizeChanger: true }} locale={{ emptyText: '暂无 Token，发布代理后即可创建' }} />
        </Card>
      </>}
    </Spin>
    <IpUsagePanel start={start} end={end} tokenId={tokenId} refresh={refresh + revision} />
  </div>
}
