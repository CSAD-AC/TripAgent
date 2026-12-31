import {
  CalendarDays,
  Clock3,
  Lock,
  MapPin,
  RefreshCw,
  ShieldAlert,
  TrainFront,
  TriangleAlert,
  Trash2,
  Wallet,
} from 'lucide-react'
import { cn } from '../lib/utils'
import type { GraphMutation, TripGraphProjection } from '../types'

interface TripGraphProps {
  version: TripGraphProjection | null
  loading?: boolean
  mutationError?: string
  onMutate: (mutation: GraphMutation) => void
}

const FIELD_LABELS: Record<string, string> = {
  destination: '目的地',
  days: '天数',
  budget: '预算',
  companions: '人数',
  preferences: '偏好',
  softRequirements: '软要求',
}

export function TripGraph({ version, loading = false, mutationError, onMutate }: TripGraphProps) {
  if (!version) {
    return (
      <section className="border-b border-warm-white-200 dark:border-charcoal-700 bg-white dark:bg-charcoal-900 px-4 py-4">
        <div className="max-w-5xl mx-auto flex items-center gap-2 text-xs text-charcoal-400">
          {loading ? <RefreshCw className="w-3.5 h-3.5 animate-spin" /> : <MapPin className="w-3.5 h-3.5" />}
          {loading ? '正在生成旅行计划视图' : '完成一次 Graph 规划后可查看按天行程与证据冲突'}
        </div>
      </section>
    )
  }

  const totalCost = Number(version.budget.totalCost || 0)
  const budget = Number(version.budget.budget || 0)
  const overBudget = Boolean(version.budget.isOverBudget)
  const projectedIds = new Set([
    ...version.legs.map((leg) => leg.routeSegmentId),
    ...version.days.flatMap((day) => [day.dayId, ...day.activities.map((activity) => activity.activityId)]),
  ])

  return (
    <section className="border-b border-warm-white-200 dark:border-charcoal-700 bg-white dark:bg-charcoal-900">
      <div className="max-w-5xl mx-auto px-4 py-4 space-y-4">
        <header className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <h2 className="text-sm font-semibold text-charcoal-900 dark:text-warm-white">
            行程总览
          </h2>
          <span className="text-[11px] text-charcoal-400">
            V{version.versionNo} · {String(version.summary.dayCount ?? version.days.length)} 天 ·
            {' '}{String(version.summary.activityCount ?? 0)} 项活动
          </span>
          <div className="ml-auto flex flex-wrap gap-1.5">
            {version.constraints.map((constraint) => (
              <span
                key={constraint.field}
                className="px-2 py-0.5 rounded-md bg-warm-white dark:bg-charcoal-800 text-[10px] text-charcoal-600 dark:text-charcoal-300"
              >
                {FIELD_LABELS[constraint.field] || constraint.field}: {formatValue(constraint.value)}
              </span>
            ))}
          </div>
        </header>

        {mutationError && (
          <p role="alert" className="text-xs text-red-600 dark:text-red-400">{mutationError}</p>
        )}

        <div className="grid lg:grid-cols-[minmax(0,1.7fr)_minmax(260px,1fr)] gap-5">
          <div className="space-y-4">
            <div>
              <div className="flex items-center gap-1.5 mb-2 text-xs font-semibold text-charcoal-700 dark:text-charcoal-200">
                <CalendarDays className="w-3.5 h-3.5 text-terracotta-500" />
                每日安排
              </div>
              <div className="space-y-3">
                {version.days.map((day) => (
                  <div
                    key={day.dayId}
                    className="relative pl-4 border-l-2 border-warm-white-200 dark:border-charcoal-700"
                  >
                    <span className="absolute -left-[5px] top-1 w-2 h-2 rounded-full bg-terracotta-500" />
                    <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                      <h3 className="text-xs font-semibold text-charcoal-800 dark:text-charcoal-100">
                        第 {day.dayIndex} 天
                      </h3>
                      {day.date && <span className="text-[10px] text-charcoal-400">{day.date}</span>}
                      {day.weather && <span className="text-[10px] text-charcoal-400">{day.weather}</span>}
                      {day.accommodation && (
                        <span className="text-[10px] text-charcoal-400">住宿: {day.accommodation}</span>
                      )}
                    </div>
                    <div className="mt-2 divide-y divide-warm-white-100 dark:divide-charcoal-700 border-y border-warm-white-100 dark:border-charcoal-700">
                      {day.activities.map((activity) => (
                        <div key={activity.activityId} className="py-2 flex items-start gap-2">
                          <MapPin className="w-3.5 h-3.5 mt-0.5 text-charcoal-400 flex-shrink-0" />
                          <div className="min-w-0 flex-1">
                            <div className="flex flex-wrap items-center gap-1.5">
                              <span className="text-xs font-medium text-charcoal-800 dark:text-charcoal-100">
                                {activity.name}
                              </span>
                              {activity.tags.map((tag) => (
                                <Tag key={tag} tag={tag} />
                              ))}
                            </div>
                            <div className="mt-0.5 flex flex-wrap gap-x-3 text-[10px] text-charcoal-400">
                              {activity.durationMin != null && (
                                <span className="inline-flex items-center gap-1">
                                  <Clock3 className="w-2.5 h-2.5" /> {activity.durationMin} 分钟
                                </span>
                              )}
                              {activity.cost != null && <span>约 ¥{activity.cost}</span>}
                              {activity.note && <span>{activity.note}</span>}
                            </div>
                          </div>
                          <RemoveEntityButton
                            label={activity.name}
                            entityId={activity.activityId}
                            disabled={loading}
                            onMutate={onMutate}
                          />
                        </div>
                      ))}
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {version.legs.length > 0 && (
              <div>
                <div className="flex items-center gap-1.5 mb-2 text-xs font-semibold text-charcoal-700 dark:text-charcoal-200">
                  <TrainFront className="w-3.5 h-3.5 text-terracotta-500" />
                  交通方案
                </div>
                <div className="divide-y divide-warm-white-100 dark:divide-charcoal-700 border-y border-warm-white-200 dark:border-charcoal-700">
                  {version.legs.map((leg) => (
                    <div key={leg.routeSegmentId} className="py-2 flex items-center gap-2">
                      <span className="text-[10px] font-semibold text-charcoal-500 dark:text-charcoal-300 w-14">
                        {leg.mode || '交通'}
                      </span>
                      <span className="text-xs text-charcoal-800 dark:text-charcoal-100">
                        {leg.from} → {leg.to}
                      </span>
                      <span className="ml-auto text-[10px] text-charcoal-400">
                        {leg.durationMin != null ? `${leg.durationMin} 分钟` : ''}
                        {leg.cost != null ? ` · ¥${leg.cost}` : ''}
                      </span>
                      <RemoveEntityButton
                        label={`${leg.from} → ${leg.to}`}
                        entityId={leg.routeSegmentId}
                        disabled={loading}
                        onMutate={onMutate}
                      />
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>

          <div className="space-y-4">
            <div className="rounded-lg border border-warm-white-200 dark:border-charcoal-700 p-3">
              <div className="flex items-center gap-1.5 text-xs font-semibold text-charcoal-700 dark:text-charcoal-200">
                <Wallet className="w-3.5 h-3.5 text-terracotta-500" />
                预算
              </div>
              <div className="mt-2 flex items-baseline gap-2">
                <span className="text-xl font-semibold text-charcoal-900 dark:text-warm-white">
                  ¥{totalCost}
                </span>
                {budget > 0 && (
                  <span className="text-[11px] text-charcoal-400">上限 ¥{budget}</span>
                )}
              </div>
              {overBudget && (
                <div className="mt-2 inline-flex items-center gap-1 text-[11px] text-red-600 dark:text-red-400">
                  <TriangleAlert className="w-3 h-3" />
                  超出 ¥{String(version.budget.overageAmount || 0)}
                </div>
              )}
              <div className="mt-3 space-y-1">
                {Object.entries((version.budget.breakdown as Record<string, number>) || {}).map(([key, value]) => (
                  <div key={key} className="flex justify-between text-[11px]">
                    <span className="text-charcoal-400">{key}</span>
                    <span className="text-charcoal-700 dark:text-charcoal-200">¥{value}</span>
                  </div>
                ))}
              </div>
            </div>

            {version.conflicts.length > 0 && (
              <div className="rounded-lg border border-mustard-200 dark:border-mustard-700 p-3">
                <div className="flex items-center gap-1.5 text-xs font-semibold text-mustard-700 dark:text-mustard-300">
                  <ShieldAlert className="w-3.5 h-3.5" />
                  待处理冲突 ({version.conflicts.length})
                </div>
                <div className="mt-2 space-y-2">
                  {version.conflicts.map((conflict, index) => (
                    <div key={`${conflict.code}-${conflict.entityId}-${index}`} className="text-[11px]">
                      <div className="flex items-start gap-2">
                        <span className="flex-1 text-charcoal-600 dark:text-charcoal-300">
                          {conflict.message}
                        </span>
                        {(conflict.code.startsWith('evidence_') || projectedIds.has(conflict.entityId)) && (
                          <button
                            type="button"
                            disabled={loading}
                            onClick={() => onMutate(mutationForConflict(conflict.code, conflict.entityId, conflict.message))}
                            className="text-[10px] font-medium text-terracotta-600 dark:text-terracotta-400 hover:underline whitespace-nowrap disabled:opacity-50"
                          >
                            {conflict.code.startsWith('evidence_') ? '刷新事实' : '移除冲突项'}
                          </button>
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </section>
  )
}

function mutationForConflict(code: string, entityId: string, message: string): GraphMutation {
  if (code.startsWith('evidence_')) {
    return {
      type: 'REFRESH_FACT',
      changes: { conflict: code },
      reason: message,
    }
  }
  return {
    type: 'REMOVE_ENTITY',
    targetEntityId: entityId,
    changes: { conflict: code },
    reason: message,
  }
}

function RemoveEntityButton({ label, entityId, disabled, onMutate }: {
  label: string
  entityId: string
  disabled: boolean
  onMutate: (mutation: GraphMutation) => void
}) {
  return (
    <button
      type="button"
      title={`移除 ${label}`}
      aria-label={`移除 ${label}`}
      disabled={disabled}
      onClick={() => onMutate({ type: 'REMOVE_ENTITY', targetEntityId: entityId, changes: {} })}
      className="p-1 rounded text-charcoal-400 hover:text-terracotta-600 dark:hover:text-terracotta-400 disabled:opacity-50"
    >
      <Trash2 className="h-3.5 w-3.5" />
    </button>
  )
}

function Tag({ tag }: { tag: string }) {
  const config = {
    locked: {
      label: '锁定',
      icon: <Lock className="w-2.5 h-2.5" />,
      className: 'bg-charcoal-900 text-warm-white dark:bg-charcoal-700',
    },
    estimated: {
      label: '估算',
      icon: null,
      className: 'bg-mustard-50 text-mustard-700 dark:bg-mustard-900/30 dark:text-mustard-300',
    },
  }[tag] || {
    label: tag,
    icon: null,
    className: 'bg-warm-white text-charcoal-500 dark:bg-charcoal-800 dark:text-charcoal-300',
  }
  return (
    <span className={cn('inline-flex items-center gap-0.5 px-1.5 py-0.5 rounded text-[9px] font-medium', config.className)}>
      {config.icon}
      {config.label}
    </span>
  )
}

function formatValue(value: unknown) {
  if (Array.isArray(value)) return value.join('、') || '无'
  if (value == null || value === '') return '-'
  return String(value)
}
