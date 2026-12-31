import { Clock3, Database, RefreshCw, ShieldCheck, X } from 'lucide-react'
import { cn } from '../lib/utils'
import type { FactRecord } from '../types'

interface EvidenceDrawerProps {
  open: boolean
  facts: FactRecord[]
  loading: boolean
  onRefresh: () => void
  onClose: () => void
}

export function EvidenceDrawer({
  open,
  facts,
  loading,
  onRefresh,
  onClose,
}: EvidenceDrawerProps) {
  if (!open) return null

  return (
    <div className="fixed inset-0 z-50 flex justify-end" role="dialog" aria-modal="true">
      <button
        type="button"
        aria-label="关闭证据抽屉"
        className="absolute inset-0 bg-charcoal-900/35"
        onClick={onClose}
      />
      <aside className="relative h-full w-full max-w-md bg-white dark:bg-charcoal-900 border-l border-warm-white-200 dark:border-charcoal-700 shadow-2xl flex flex-col">
        <header className="flex items-center gap-3 px-4 py-3 border-b border-warm-white-200 dark:border-charcoal-700">
          <div className="w-8 h-8 rounded-lg bg-sage-50 dark:bg-sage-900/30 flex items-center justify-center">
            <Database className="w-4 h-4 text-sage-600 dark:text-sage-400" />
          </div>
          <div>
            <h2 className="text-sm font-semibold text-charcoal-900 dark:text-warm-white">
              事实与证据
            </h2>
            <p className="text-[11px] text-charcoal-400">来源、抓取时间、有效期与可信级别</p>
          </div>
          <button
            type="button"
            onClick={onRefresh}
            disabled={loading}
            aria-label="刷新事实"
            className="ml-auto p-1.5 rounded-md text-charcoal-400 hover:bg-warm-white dark:hover:bg-charcoal-800 disabled:opacity-50"
          >
            <RefreshCw className={cn('w-4 h-4', loading && 'animate-spin')} />
          </button>
          <button
            type="button"
            onClick={onClose}
            aria-label="关闭"
            className="p-1.5 rounded-md text-charcoal-400 hover:bg-warm-white dark:hover:bg-charcoal-800"
          >
            <X className="w-4 h-4" />
          </button>
        </header>

        <div className="flex-1 overflow-y-auto px-4">
          {!loading && facts.length === 0 && (
            <div className="py-12 text-center text-xs text-charcoal-400">
              暂无已记录事实
            </div>
          )}
          <div className="divide-y divide-warm-white-100 dark:divide-charcoal-700">
            {facts.map((fact) => (
              <article key={fact.id} className="py-3 space-y-1.5">
                <div className="flex items-start gap-2">
                  <div className="min-w-0 flex-1">
                    <h3 className="text-xs font-semibold text-charcoal-800 dark:text-charcoal-100 break-all">
                      {fact.logicalKey}
                    </h3>
                    <p className="text-[10px] text-charcoal-400">
                      {fact.factKind} · v{fact.version}
                    </p>
                  </div>
                  <span className={cn(
                    'px-1.5 py-0.5 rounded text-[10px] font-medium',
                    fact.confidence === 'verified'
                      ? 'bg-sage-50 text-sage-700 dark:bg-sage-900/30 dark:text-sage-300'
                      : 'bg-mustard-50 text-mustard-700 dark:bg-mustard-900/30 dark:text-mustard-300',
                  )}>
                    {fact.confidence}
                  </span>
                  <span className={cn(
                    'px-1.5 py-0.5 rounded text-[10px] font-medium',
                    fact.validityStatus === 'fresh'
                      ? 'bg-warm-white text-charcoal-500 dark:bg-charcoal-800 dark:text-charcoal-300'
                      : 'bg-red-50 text-red-700 dark:bg-red-900/30 dark:text-red-300',
                  )}>
                    {fact.validityStatus}
                  </span>
                </div>

                <div className="flex items-center gap-1.5 text-[10px] text-charcoal-500 dark:text-charcoal-400">
                  <ShieldCheck className="w-3 h-3 flex-shrink-0" />
                  <span className="truncate">{fact.sourceType}: {fact.sourceRef}</span>
                </div>
                <div className="flex items-center gap-1.5 text-[10px] text-charcoal-400">
                  <Clock3 className="w-3 h-3 flex-shrink-0" />
                  <span>抓取 {formatTime(fact.fetchedAt)}</span>
                  {fact.validUntil && <span>· 有效至 {formatTime(fact.validUntil)}</span>}
                </div>
                <pre className="text-[10px] leading-relaxed text-charcoal-500 dark:text-charcoal-400 whitespace-pre-wrap break-all max-h-28 overflow-hidden">
                  {typeof fact.value === 'string' ? fact.value : JSON.stringify(fact.value, null, 2)}
                </pre>
              </article>
            ))}
          </div>
        </div>
      </aside>
    </div>
  )
}

function formatTime(value?: string | null) {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { hour12: false })
}
