<script setup lang="ts">
import {
  computed,
  ref,
  watch,
  onUnmounted,
} from 'vue'

import axios from 'axios'

import { useAuthStore } from '../stores/auth'

import { getAdminTrades } from '../api/tradeHistory'
import { adminCancelTrade } from '../api/adminTrades'

import type {
  TradeListItemResponse,
} from '../api/tradeHistory'

import type {
  TradeStatus,
  TradeCancellationReason,
} from '../api/trades'

type StatusFilter = 'ALL' | TradeStatus

const authStore = useAuthStore()

const statusFilter = ref<StatusFilter>('ALL')

const page = ref(1)
const pageSize = 20
const total = ref(0)

const items = ref<TradeListItemResponse[]>([])

const loading = ref(false)
const submitting = ref(false)

const errorMessage = ref('')
const successMessage = ref('')

const selectedTrade =
  ref<TradeListItemResponse | null>(null)

const cancellationReason = ref('')

let requestVersion = 0
let disposed = false

const filters: {
  value: StatusFilter
  label: string
}[] = [
  { value: 'ALL', label: '全部' },
  { value: 'IN_PROGRESS', label: '进行中' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'CANCELLED', label: '已取消' },
]

const statusLabels: Record<TradeStatus, string> = {
  IN_PROGRESS: '履约中',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
}

const cancellationLabels:
  Record<TradeCancellationReason, string> = {
    MUTUAL_AGREEMENT: '双方协商取消',
    TIMEOUT: '履约超时',
    ADMIN_CANCELLED: '管理员主动取消',
    ADMIN_OFF_SHELF: '管理员强制下架商品',
    ACCOUNT_BANNED: '交易参与者被封禁',
  }

const isAdmin = computed(() => {
  return authStore.user?.role === 'ADMIN'
})

const totalPages = computed(() => {
  return Math.max(
    1,
    Math.ceil(total.value / pageSize),
  )
})

const reasonLength = computed(() => {
  return cancellationReason.value.trim().length
})

const canSubmitCancellation = computed(() => {
  return (
    isAdmin.value &&
    selectedTrade.value?.status === 'IN_PROGRESS' &&
    reasonLength.value > 0 &&
    reasonLength.value <= 255 &&
    !submitting.value &&
    !loading.value
  )
})

function formatPrice(value: number): string {
  const price = Number(value)

  return Number.isFinite(price)
    ? `¥${price.toFixed(2)}`
    : '价格未知'
}

function formatDate(
  value: string | null,
): string {
  if (!value) return '—'

  const hasTimezone =
    /(?:Z|[+-]\d{2}:\d{2})$/.test(value)

  const timestamp = Date.parse(
    hasTimezone ? value : `${value}+08:00`,
  )

  if (!Number.isFinite(timestamp)) {
    return '—'
  }

  return new Date(timestamp).toLocaleString(
    'zh-CN',
    {
      timeZone: 'Asia/Shanghai',
      hour12: false,
    },
  )
}

function getErrorMessage(
  error: unknown,
  fallback: string,
): string {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status

    if (status === 401) {
      return '登录已失效，请重新登录'
    }

    if (status === 403) {
      return '当前账户没有管理员权限'
    }

    if (status === 404) {
      return '指定交易不存在'
    }

    if (status === 409) {
      return '交易状态已经发生变化，请刷新列表'
    }

    const message = error.response?.data?.message

    if (
      status === 400 &&
      typeof message === 'string' &&
      message.trim()
    ) {
      return message
    }
  }

  return fallback
}

async function loadTrades() {
  if (disposed) return

  const version = ++requestVersion

  const userId = authStore.user?.id
  const requestedPage = page.value
  const requestedFilter = statusFilter.value

  loading.value = true
  errorMessage.value = ''

  items.value = []

  try {
    if (!userId || !isAdmin.value) {
      total.value = 0

      errorMessage.value =
        '当前账户没有管理员权限'

      return
    }

    const result = await getAdminTrades({
      status:
        requestedFilter === 'ALL'
          ? undefined
          : requestedFilter,

      page: requestedPage,
      size: pageSize,
    })

    if (
      disposed ||
      requestVersion !== version ||
      authStore.user?.id !== userId ||
      !isAdmin.value
    ) {
      return
    }

    total.value = result.total

    const lastPage = Math.max(
      1,
      Math.ceil(result.total / pageSize),
    )

    if (requestedPage > lastPage) {
      page.value = lastPage

      await loadTrades()
      return
    }

    items.value = result.items
  } catch (error) {
    if (
      disposed ||
      requestVersion !== version
    ) {
      return
    }

    total.value = 0
    items.value = []

    errorMessage.value = getErrorMessage(
      error,
      '管理员交易列表加载失败',
    )
  } finally {
    if (
      !disposed &&
      requestVersion === version
    ) {
      loading.value = false
    }
  }
}

function clearSelection() {
  selectedTrade.value = null
  cancellationReason.value = ''
}

function changeFilter(
  filter: StatusFilter,
) {
  if (
    submitting.value ||
    statusFilter.value === filter
  ) {
    return
  }

  clearSelection()

  statusFilter.value = filter
  page.value = 1
  total.value = 0

  successMessage.value = ''

  void loadTrades()
}

function changePage(
  targetPage: number,
) {
  if (
    submitting.value ||
    loading.value ||
    targetPage < 1 ||
    targetPage > totalPages.value ||
    targetPage === page.value
  ) {
    return
  }

  clearSelection()

  page.value = targetPage

  successMessage.value = ''

  void loadTrades()
}

function refreshTrades() {
  if (
    loading.value ||
    submitting.value
  ) {
    return
  }

  clearSelection()

  successMessage.value = ''

  void loadTrades()
}

function selectTrade(
  trade: TradeListItemResponse,
) {
  if (
    !isAdmin.value ||
    submitting.value ||
    loading.value ||
    trade.status !== 'IN_PROGRESS'
  ) {
    return
  }

  selectedTrade.value = trade
  cancellationReason.value = ''

  errorMessage.value = ''
  successMessage.value = ''
}

function closeCancellation() {
  if (submitting.value) return

  clearSelection()
}

async function submitCancellation() {
  if (!canSubmitCancellation.value) {
    return
  }

  const trade = selectedTrade.value

  if (!trade) return

  const userId = authStore.user?.id

  const tradeId = trade.tradeId

  const reason =
    cancellationReason.value.trim()

  const confirmed = window.confirm(
    `确定以管理员身份取消交易 #${tradeId} 吗？\n\n` +
    '本次交易将永久结束，关联商品将被下架，' +
    '已有履约确认记录仍然保留。',
  )

  if (!confirmed) return

  submitting.value = true

  errorMessage.value = ''
  successMessage.value = ''

  function stillCurrent() {
    return (
      !disposed &&
      isAdmin.value &&
      authStore.user?.id === userId
    )
  }

  try {
    await adminCancelTrade(
      tradeId,
      reason,
    )

    if (!stillCurrent()) return

    clearSelection()

    successMessage.value =
      `交易 #${tradeId} 已取消，关联商品已下架`

    await loadTrades()
  } catch (error) {
    if (!stillCurrent()) return

    const message = getErrorMessage(
      error,
      '管理员取消交易失败',
    )

    clearSelection()

    await loadTrades()

    if (stillCurrent()) {
      errorMessage.value = message
    }
  } finally {
    if (stillCurrent()) {
      submitting.value = false
    }
  }
}

watch(
  [
    () => authStore.user?.id,
    () => authStore.user?.role,
  ],
  () => {
    requestVersion++

    clearSelection()

    items.value = []
    page.value = 1
    total.value = 0

    submitting.value = false
    successMessage.value = ''

    void loadTrades()
  },
  { immediate: true },
)

onUnmounted(() => {
  disposed = true
  requestVersion++

  items.value = []

  clearSelection()
})
</script>

<template>
  <main class="page">
    <div class="container">
      <header class="header">
        <RouterLink to="/" class="brand">
          <span class="brand-icon">C</span>
          <span>CampusTrade 管理后台</span>
        </RouterLink>

        <RouterLink
          to="/admin"
          class="text-link"
        >
          返回管理后台
        </RouterLink>
      </header>

      <div class="page-heading">
        <div>
          <h1>正式交易管理</h1>

          <p>
            查看交易记录并执行必要的治理操作。
          </p>
        </div>

        <button
          type="button"
          class="secondary-button"
          :disabled="loading || submitting"
          @click="refreshTrades"
        >
          刷新列表
        </button>
      </div>

      <section
        v-if="!isAdmin"
        class="state-panel"
      >
        当前账户没有管理员权限。
      </section>

      <template v-else>
        <p class="governance-note">
          管理员取消交易将终止履约并下架商品。
          请仅在确有治理需要时执行，并填写明确原因。
        </p>

        <nav
          class="filter-bar"
          aria-label="交易状态筛选"
        >
          <button
            v-for="filter in filters"
            :key="filter.value"
            type="button"
            class="filter-button"
            :class="{
              active:
                statusFilter === filter.value,
            }"
            :disabled="submitting"
            :aria-pressed="
              statusFilter === filter.value
            "
            @click="changeFilter(filter.value)"
          >
            {{ filter.label }}
          </button>
        </nav>

        <p
          v-if="successMessage"
          class="success-message"
          role="status"
        >
          {{ successMessage }}
        </p>

        <p
          v-if="errorMessage"
          class="error-message"
          role="alert"
        >
          {{ errorMessage }}
        </p>

        <section
          v-if="loading"
          class="state-panel"
        >
          正在加载交易记录...
        </section>

        <section
          v-else-if="items.length === 0"
          class="state-panel"
        >
          {{
            errorMessage
              ? '当前无法显示交易记录'
              : '当前筛选条件下暂无交易'
          }}
        </section>

        <template v-else>
          <div class="list-heading">
            <span>共 {{ total }} 笔交易</span>

            <span>
              第 {{ page }} / {{ totalPages }} 页
            </span>
          </div>

          <section class="trade-list">
            <article
              v-for="trade in items"
              :key="trade.tradeId"
              class="trade-card"
            >
              <div class="card-heading">
                <span class="muted">
                  交易 #{{ trade.tradeId }}
                  · 商品 #{{ trade.productId }}
                </span>

                <span
                  class="status-label"
                  :class="
                    trade.status.toLowerCase()
                  "
                >
                  {{ statusLabels[trade.status] }}
                </span>
              </div>

              <div class="product-heading">
                <h2>{{ trade.productTitle }}</h2>

                <strong class="price">
                  {{ formatPrice(trade.price) }}
                </strong>
              </div>

              <div class="trade-information">
                <div class="info-row">
                  <span>卖家</span>
                  <strong>
                    #{{ trade.sellerId }}
                  </strong>
                </div>

                <div class="info-row">
                  <span>买家</span>
                  <strong>
                    #{{ trade.buyerId }}
                  </strong>
                </div>

                <div class="info-row">
                  <span>交易建立时间</span>

                  <strong>
                    {{
                      formatDate(trade.createdAt)
                    }}
                  </strong>
                </div>

                <div class="info-row">
                  <span>履约截止时间</span>

                  <strong>
                    {{
                      formatDate(
                        trade.fulfillmentDeadline,
                      )
                    }}
                  </strong>
                </div>

                <div class="info-row">
                  <span>卖家确认时间</span>

                  <strong>
                    {{
                      formatDate(
                        trade.sellerConfirmedAt,
                      )
                    }}
                  </strong>
                </div>

                <div class="info-row">
                  <span>买家确认时间</span>

                  <strong>
                    {{
                      formatDate(
                        trade.buyerConfirmedAt,
                      )
                    }}
                  </strong>
                </div>

                <div
                  v-if="
                    trade.status === 'COMPLETED'
                  "
                  class="info-row"
                >
                  <span>交易完成时间</span>

                  <strong>
                    {{
                      formatDate(trade.completedAt)
                    }}
                  </strong>
                </div>

                <template
                  v-if="
                    trade.status === 'CANCELLED'
                  "
                >
                  <div class="info-row">
                    <span>交易取消时间</span>

                    <strong>
                      {{
                        formatDate(
                          trade.cancelledAt,
                        )
                      }}
                    </strong>
                  </div>

                  <div class="info-row">
                    <span>取消原因</span>

                    <strong>
                      {{
                        trade.cancellationReason
                          ? cancellationLabels[
                              trade.cancellationReason
                            ]
                          : '暂无原因信息'
                      }}
                    </strong>
                  </div>
                </template>
              </div>

              <footer
                v-if="
                  trade.status === 'IN_PROGRESS'
                "
                class="card-footer"
              >
                <button
                  type="button"
                  class="outline-danger-button"
                  :disabled="
                    submitting || loading
                  "
                  @click="selectTrade(trade)"
                >
                  管理员取消交易
                </button>
              </footer>

              <form
                v-if="
                  selectedTrade?.tradeId ===
                  trade.tradeId
                "
                class="cancellation-form"
                @submit.prevent="
                  submitCancellation
                "
              >
                <h3>
                  取消交易 #{{ trade.tradeId }}
                </h3>

                <label
                  :for="
                    `cancel-reason-${trade.tradeId}`
                  "
                >
                  取消原因
                </label>

                <textarea
                  :id="
                    `cancel-reason-${trade.tradeId}`
                  "
                  v-model="cancellationReason"
                  placeholder="请输入具体的治理原因"
                  maxlength="255"
                  rows="4"
                  :disabled="submitting"
                  required
                />

                <span class="muted">
                  {{ reasonLength }} / 255
                </span>

                <p class="muted">
                  取消后不可恢复原交易。
                  已有履约记录仍然保留。
                </p>

                <div class="form-actions">
                  <button
                    type="submit"
                    class="danger-button"
                    :disabled="
                      !canSubmitCancellation
                    "
                  >
                    {{
                      submitting
                        ? '正在处理...'
                        : '确认取消交易'
                    }}
                  </button>

                  <button
                    type="button"
                    class="secondary-button"
                    :disabled="submitting"
                    @click="closeCancellation"
                  >
                    返回
                  </button>
                </div>
              </form>
            </article>
          </section>

          <nav class="pagination">
            <button
              type="button"
              class="secondary-button"
              :disabled="
                page <= 1 ||
                submitting ||
                loading
              "
              @click="changePage(page - 1)"
            >
              上一页
            </button>

            <span>
              {{ page }} / {{ totalPages }}
            </span>

            <button
              type="button"
              class="secondary-button"
              :disabled="
                page >= totalPages ||
                submitting ||
                loading
              "
              @click="changePage(page + 1)"
            >
              下一页
            </button>
          </nav>
        </template>
      </template>

      <p class="timezone">
        以上时间均为北京时间。
      </p>
    </div>
  </main>
</template>

<style scoped>
.page {
  min-height: 100vh;
  background: #f7f8fc;
  color: #202536;
}

.container {
  width: min(1000px, 100%);
  margin: 0 auto;
  padding: 0 28px 60px;
  box-sizing: border-box;
}

.header {
  min-height: 84px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  border-bottom: 1px solid #e5eaf3;
}

.brand {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  color: #202536;
  font-size: 20px;
  font-weight: 750;
  text-decoration: none;
}

.brand-icon {
  display: grid;
  place-items: center;
  width: 37px;
  height: 37px;
  border-radius: 10px;
  background: #4169e1;
  color: white;
}

.text-link {
  color: #4169e1;
  text-decoration: none;
  font-size: 14px;
}

.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 18px;
  padding: 32px 0 24px;
}

.page-heading h1 {
  margin: 0 0 10px;
  font-size: 30px;
}

.page-heading p,
.muted {
  margin: 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.8;
}

.governance-note {
  padding: 15px;
  margin: 0 0 20px;
  border: 1px solid #fde68a;
  border-radius: 9px;
  background: #fffbeb;
  color: #92400e;
  font-size: 13px;
  line-height: 1.8;
}

.filter-bar {
  display: flex;
  gap: 8px;
  padding: 8px;
  margin-bottom: 22px;
  border: 1px solid #e5eaf3;
  border-radius: 12px;
  background: white;
}

.filter-button {
  flex: 1;
  padding: 11px 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #64748b;
  font-size: 14px;
  cursor: pointer;
}

.filter-button.active {
  background: #eef2ff;
  color: #4169e1;
  font-weight: 650;
}

.list-heading {
  display: flex;
  justify-content: space-between;
  margin-bottom: 14px;
  color: #64748b;
  font-size: 13px;
}

.trade-list {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.trade-card {
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 23px;
  border: 1px solid #e5eaf3;
  border-radius: 14px;
  background: white;
}

.card-heading,
.product-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.product-heading h2 {
  margin: 0;
  font-size: 19px;
  overflow-wrap: anywhere;
}

.price {
  font-size: 22px;
}

.status-label {
  padding: 6px 10px;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 650;
}

.status-label.in_progress {
  background: #dcfce7;
  color: #16803c;
}

.status-label.completed {
  background: #eef2ff;
  color: #4169e1;
}

.status-label.cancelled {
  background: #f1f5f9;
  color: #64748b;
}

.trade-information {
  display: grid;
  grid-template-columns: repeat(
    2,
    minmax(0, 1fr)
  );
  gap: 12px 28px;
  padding: 16px;
  border-radius: 9px;
  background: #f8fafc;
}

.info-row {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 13px;
}

.info-row span {
  color: #64748b;
}

.info-row strong {
  color: #334155;
  font-weight: 500;
}

.card-footer {
  display: flex;
  justify-content: flex-end;
}

.secondary-button,
.danger-button,
.outline-danger-button {
  padding: 10px 16px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: white;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.secondary-button {
  border-color: #dce3ee;
  color: #475569;
}

.outline-danger-button {
  border-color: #fecaca;
  color: #b91c1c;
}

.danger-button {
  background: #b91c1c;
  color: white;
}

button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.cancellation-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px;
  border: 1px solid #fecaca;
  border-radius: 10px;
  background: #fffafa;
}

.cancellation-form h3 {
  margin: 0;
  font-size: 15px;
  color: #991b1b;
}

.cancellation-form label {
  font-size: 14px;
  font-weight: 600;
}

.cancellation-form textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 12px;
  border: 1px solid #dce3ee;
  border-radius: 8px;
  background: white;
  font: inherit;
  font-size: 14px;
  resize: vertical;
}

.form-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

.state-panel {
  padding: 42px 20px;
  border: 1px solid #e5eaf3;
  border-radius: 14px;
  background: white;
  text-align: center;
  color: #64748b;
  font-size: 14px;
}

.success-message,
.error-message {
  padding: 13px;
  margin: 0 0 16px;
  border-radius: 8px;
  font-size: 14px;
  line-height: 1.8;
}

.success-message {
  color: #166534;
  background: #f0fdf4;
}

.error-message {
  color: #b91c1c;
  background: #fef2f2;
}

.pagination {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 20px;
  margin-top: 28px;
  color: #64748b;
  font-size: 14px;
}

.timezone {
  text-align: center;
  margin: 22px 0 0;
  color: #94a3b8;
  font-size: 12px;
}

@media (max-width: 600px) {
  .container {
    padding: 0 16px 40px;
  }

  .brand {
    font-size: 16px;
  }

  .page-heading h1 {
    font-size: 26px;
  }

  .trade-card {
    padding: 17px;
  }

  .trade-information {
    grid-template-columns: 1fr;
  }
}
</style>