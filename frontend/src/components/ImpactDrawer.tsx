import { Ban, GitBranch, Layers, Loader2, RefreshCw, ShieldAlert, X } from 'lucide-react'
import { cn } from '../lib/utils'
import type { GraphImpactPreview } from '../types'

interface ImpactDrawerProps {
  open: boolean
  preview: GraphImpactPreview | null
  busy: boolean
  onCancel: () => void
  onConfirm: () => void
  onFork?: () => void
}

const NODE_LABELS: Record<string, string> = {
  manager: '需求约束',
  route: '交通路线',
  itinerary: '每日行程',
  budget: '预算精算',
  validation: '方案校验',
  report: '旅行报告',
}

const REASON_LABELS: Record<string, string> = {
  input_changed: '输入发生变化',
  upstream_unchanged: '上游输入未变化',
  upstream_rerun: '依赖节点需要重算',
  explicit_refresh: '显式刷新事实',
  entity_removal: '应用实体删除',
  lock_conflict: '锁定项与硬约束冲突',
  artifact_missing: '缺少可复用产物',
}

function statusStyle(status: string) {
  if (status === 'REUSE') {
    return {
      label: '复用',
      className: 'bg-mustard-50 text-mustard-700 border-mustard-200 dark:bg-mustard-900/30 dark:text-mustard-300 dark:border-mustard-700',
    }
  }
  if (status === 'BLOCKED') {
    return {
      label: '阻塞',
      className: 'bg-red-50 text-red-700 border-red-200 dark:bg-red-900/30 dark:text-red-300 dark:border-red-800',
    }
  }
  return {
    label: '重算',
    className: 'bg-terracotta-50 text-terracotta-700 border-terracotta-200 dark:bg-terracotta-900/30 dark:text-terracotta-300 dark:border-terracotta-700',
  }
}

export function ImpactDrawer({
  open,
  preview,
  busy,
  onCancel,
  onConfirm,
  onFork,
}: ImpactDrawerProps) {
  if (!open || !preview) return null

  const reused = preview.nodes.filter((node) => node.status === 'REUSE').length
  const rerun = preview.nodes.filter((node) => node.status === 'RERUN').length
  const blocked = preview.nodes.filter((node) => node.status === 'BLOCKED').length

  return (
    <div className="fixed inset-0 z-50 flex justify-end" role="dialog" aria-modal="true">
      <button
        type="button"
        aria-label="关闭影响预览"
        className="absolute inset-0 bg-charcoal-900/35"
        onClick={busy ? undefined : onCancel}
      />
      <aside className="relative h-full w-full max-w-md bg-white dark:bg-charcoal-900 border-l border-warm-white-200 dark:border-charcoal-700 shadow-2xl flex flex-col">
        <header className="flex items-center gap-3 px-4 py-3 border-b border-warm-white-200 dark:border-charcoal-700">
          <div className="w-8 h-8 rounded-lg bg-terracotta-50 dark:bg-terracotta-900/30 flex items-center justify-center">
            <Layers className="w-4 h-4 text-terracotta-600 dark:text-terracotta-400" />
          </div>
          <div className="min-w-0">
            <h2 className="text-sm font-semibold text-charcoal-900 dark:text-warm-white">
              变更影响预览
            </h2>
            <p className="text-[11px] text-charcoal-400 dark:text-charcoal-500">
              执行前确认哪些结果可复用、哪些节点会重新调用模型
            </p>
          </div>
          <button
            type="button"
            onClick={onCancel}
            disabled={busy}
            aria-label="关闭"
            className="ml-auto p-1.5 rounded-md text-charcoal-400 hover:bg-warm-white dark:hover:bg-charcoal-800 disabled:opacity-50"
          >
            <X className="w-4 h-4" />
          </button>
        </header>

        <div className="flex-1 overflow-y-auto px-4 py-4 space-y-4">
          <div className="grid grid-cols-3 gap-2">
            <Metric icon={<GitBranch className="w-3.5 h-3.5" />} label="复用" value={reused} tone="mustard" />
            <Metric icon={<RefreshCw className="w-3.5 h-3.5" />} label="重算" value={rerun} tone="terracotta" />
            <Metric icon={<Ban className="w-3.5 h-3.5" />} label="阻塞" value={blocked} tone={blocked ? 'red' : 'neutral'} />
          </div>

          <div className="flex items-center justify-between rounded-lg border border-warm-white-200 dark:border-charcoal-700 px-3 py-2 text-xs">
            <span className="text-charcoal-500 dark:text-charcoal-400">预计调用上限</span>
            <span className="font-semibold text-charcoal-900 dark:text-warm-white">
              {preview.estimatedCalls} 次
            </span>
          </div>

          {preview.blocked && (
            <div className="flex gap-2 rounded-lg border border-red-200 dark:border-red-800 bg-red-50 dark:bg-red-900/20 px-3 py-2 text-xs text-red-700 dark:text-red-300">
              <ShieldAlert className="w-4 h-4 flex-shrink-0 mt-0.5" />
              <span>当前修改与锁定项或硬约束冲突，需要先解锁或调整输入。</span>
            </div>
          )}

          <div>
            <h3 className="text-xs font-semibold text-charcoal-700 dark:text-charcoal-200 mb-2">
              节点执行计划
            </h3>
            <div className="divide-y divide-warm-white-100 dark:divide-charcoal-700 border-y border-warm-white-200 dark:border-charcoal-700">
              {preview.nodes.map((node) => {
                const style = statusStyle(node.status)
                return (
                  <div key={node.nodeId} className="py-2.5 flex items-start gap-3">
                    <div className="flex-1 min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="text-xs font-medium text-charcoal-800 dark:text-charcoal-100">
                          {NODE_LABELS[node.nodeId] || node.nodeId}
                        </span>
                        <span className={cn(
                          'px-1.5 py-0.5 rounded border text-[10px] font-medium',
                          style.className,
                        )}>
                          {style.label}
                        </span>
                      </div>
                      <p className="mt-1 text-[11px] text-charcoal-400 dark:text-charcoal-500">
                        {node.reasons.map((reason) => REASON_LABELS[reason] || reason).join('、')}
                      </p>
                    </div>
                    <span className="text-[10px] text-charcoal-400 whitespace-nowrap">
                      {node.estimatedCalls} 次调用
                    </span>
                  </div>
                )
              })}
            </div>
          </div>
        </div>

        <footer className="px-4 py-3 border-t border-warm-white-200 dark:border-charcoal-700 flex items-center gap-2">
          <button
            type="button"
            onClick={onCancel}
            disabled={busy}
            className="px-3 py-2 rounded-md text-xs font-medium text-charcoal-600 dark:text-charcoal-300 hover:bg-warm-white dark:hover:bg-charcoal-800 disabled:opacity-50"
          >
            取消
          </button>
          <div className="flex-1" />
          {onFork && (
            <button
              type="button"
              onClick={onFork}
              disabled={busy || preview.blocked}
              className="inline-flex items-center gap-1.5 px-3 py-2 rounded-md border border-warm-white-200 dark:border-charcoal-700 text-xs font-medium text-charcoal-700 dark:text-charcoal-200 hover:bg-warm-white dark:hover:bg-charcoal-800 disabled:opacity-50"
            >
              <GitBranch className="w-3.5 h-3.5" />
              创建分支
            </button>
          )}
          <button
            type="button"
            onClick={onConfirm}
            disabled={busy || preview.blocked}
            className="inline-flex items-center gap-1.5 px-3 py-2 rounded-md bg-terracotta-500 text-xs font-semibold text-white hover:bg-terracotta-600 disabled:opacity-50"
          >
            {busy ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <RefreshCw className="w-3.5 h-3.5" />}
            确认重算
          </button>
        </footer>
      </aside>
    </div>
  )
}

function Metric({
  icon,
  label,
  value,
  tone,
}: {
  icon: React.ReactNode
  label: string
  value: number
  tone: 'mustard' | 'terracotta' | 'red' | 'neutral'
}) {
  const toneClass = {
    mustard: 'text-mustard-600 dark:text-mustard-400',
    terracotta: 'text-terracotta-600 dark:text-terracotta-400',
    red: 'text-red-600 dark:text-red-400',
    neutral: 'text-charcoal-400',
  }[tone]
  return (
    <div className="rounded-lg border border-warm-white-200 dark:border-charcoal-700 px-3 py-2">
      <div className={cn('flex items-center gap-1 text-[10px]', toneClass)}>
        {icon}
        {label}
      </div>
      <div className="mt-1 text-lg font-semibold text-charcoal-900 dark:text-warm-white">
        {value}
      </div>
    </div>
  )
}
