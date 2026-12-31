import { ArrowRight, CheckCircle2, GitCompareArrows, Loader2, X } from 'lucide-react'
import { cn } from '../lib/utils'
import type { GraphDiff } from '../types'

interface BranchCompareProps {
  left: GraphDiff | null
  right?: GraphDiff | null
  busy?: boolean
  onPromote: () => void
  onClose?: () => void
}

const SECTIONS: Array<{ key: keyof GraphDiff; label: string }> = [
  { key: 'constraints', label: '约束' },
  { key: 'route', label: '交通' },
  { key: 'itinerary', label: '行程' },
  { key: 'budget', label: '预算' },
  { key: 'validation', label: '校验' },
  { key: 'callStats', label: '调用成本' },
]

export function BranchCompare({
  left,
  busy = false,
  onPromote,
  onClose,
}: BranchCompareProps) {
  if (!left) return null

  return (
    <section className="border-b border-warm-white-200 dark:border-charcoal-700 bg-white dark:bg-charcoal-900">
      <div className="max-w-5xl mx-auto px-4 py-3">
        <div className="flex items-center gap-2">
          <GitCompareArrows className="w-4 h-4 text-terracotta-500" />
          <h2 className="text-sm font-semibold text-charcoal-900 dark:text-warm-white">
            分支比较
          </h2>
          <span className="text-[11px] font-mono text-charcoal-400">
            {left.leftRunId.slice(0, 8)}
          </span>
          <ArrowRight className="w-3 h-3 text-charcoal-300" />
          <span className="text-[11px] font-mono text-charcoal-400">
            {left.rightRunId.slice(0, 8)}
          </span>
          {left.equal && (
            <span className="inline-flex items-center gap-1 text-[11px] text-sage-600 dark:text-sage-400">
              <CheckCircle2 className="w-3 h-3" /> 方案一致
            </span>
          )}
          <div className="ml-auto flex items-center gap-2">
            <button
              type="button"
              onClick={onPromote}
              disabled={busy}
              className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-md bg-charcoal-900 dark:bg-charcoal-700 text-[11px] font-medium text-warm-white hover:bg-charcoal-700 disabled:opacity-50"
            >
              {busy && <Loader2 className="w-3 h-3 animate-spin" />}
              设为当前方案
            </button>
            {onClose && (
              <button
                type="button"
                onClick={onClose}
                aria-label="关闭分支比较"
                className="p-1.5 rounded-md text-charcoal-400 hover:bg-warm-white dark:hover:bg-charcoal-800"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            )}
          </div>
        </div>

        <div className="mt-3 grid grid-cols-2 md:grid-cols-3 gap-x-4 gap-y-2">
          {SECTIONS.map((section) => {
            const data = left[section.key] as Record<string, unknown> | undefined
            const equal = Boolean(data?.equal)
            return (
              <div
                key={section.key}
                className="py-2 border-t border-warm-white-200 dark:border-charcoal-700 min-w-0"
              >
                <div className="flex items-center gap-2">
                  <span className="text-[11px] font-semibold text-charcoal-600 dark:text-charcoal-300">
                    {section.label}
                  </span>
                  <span className={cn(
                    'text-[10px]',
                    equal
                      ? 'text-sage-600 dark:text-sage-400'
                      : 'text-terracotta-600 dark:text-terracotta-400',
                  )}>
                    {equal ? '一致' : '有差异'}
                  </span>
                </div>
                {!equal && (
                  <pre className="mt-1 text-[9px] leading-relaxed text-charcoal-400 dark:text-charcoal-500 whitespace-pre-wrap break-all max-h-20 overflow-hidden">
                    {JSON.stringify(data || {}, null, 2)}
                  </pre>
                )}
              </div>
            )
          })}
        </div>
      </div>
    </section>
  )
}
