<script setup lang="ts">
import {
  computed,
  ref,
  watch,
  onUnmounted,
} from 'vue'

import axios from 'axios'

import { useAuthStore } from '../stores/auth'

import { getMyTrades } from '../api/tradeHistory'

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
const errorMessage = ref('')

let requestVersion = 0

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

const totalPages = computed(() => {
  return Math.max(
    1,
    Math.ceil(total.value / pageSize),
  )
})

const emptyMessage = computed(() => {
  switch (statusFilter.value) {
    case 'IN_PROGRESS':
      return '当前没有正在履约的交易'

    case 'COMPLETED':
      return '暂无已完成的交易'

    case 'CANCELLED':
      return '暂无已取消的交易'

    default:
      return '你还没有正式交易记录'
  }
})

function roleLabel(
  trade: TradeListItemResponse,
): string {
  const userId = authStore.user?.id

  if (trade.sellerId === userId) {
    return '我是卖家'
  }

  if (trade.buyerId === userId) {
    return '我是买家'
  }

  return '未知身份'
}

function myConfirmed(
  trade: TradeListItemResponse,
): boolean {
  const userId = authStore.user?.id

  if (trade.sellerId === userId) {
    return Boolean(trade.sellerConfirmedAt)
  }

  if (trade.buyerId === userId) {
    return Boolean(trade.buyerConfirmedAt)
  }

  return false
}

function counterpartyConfirmed(
  trade: TradeListItemResponse,
): boolean {
  const userId = authStore.user?.id

  if (trade.sellerId === userId) {
    return Boolean(trade.buyerConfirmedAt)
  }

  if (trade.buyerId === userId) {
    return Boolean(trade.sellerConfirmedAt)
  }

  return false
}

function formatPrice(
  value: number,
): string {
  const price = Number(value)

  return Number.isFinite(price)
    ? `¥${price.toFixed(2)}`
    : '价格待确认'
}

function formatDate(
  value: string | null,
): string {
  if (!value) return '暂无时间信息'

  const hasTimezone =
    /(?:Z|[+-]\d{2}:\d{2})$/.test(value)

  const timestamp = Date.parse(
    hasTimezone ? value : `${value}+08:00`,
  )

  if (!Number.isFinite(timestamp)) {
    return '暂无时间信息'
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
): string {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status

    if (status === 401) {
      return '登录已失效，请重新登录'
    }

    if (status === 403) {
      return '当前账户无权查看交易记录'
    }

    if (status === 400) {
      return '查询参数不合法，请重新加载'
    }
  }

  return '交易列表加载失败，请稍后重试'
}

async function loadTrades() {
  const version = ++requestVersion

  const userId = authStore.user?.id

  const requestedPage = page.value

  const requestedFilter = statusFilter.value

  loading.value = true
  errorMessage.value = ''

  items.value = []

  try {
    if (!userId) {
      total.value = 0
      errorMessage.value = '请先登录'
      return
    }

    const result = await getMyTrades({
      status:
        requestedFilter === 'ALL'
          ? undefined
          : requestedFilter,

      page: requestedPage,
      size: pageSize,
    })

    if (
      version !== requestVersion ||
      authStore.user?.id !== userId ||
      statusFilter.value !== requestedFilter ||
      page.value !== requestedPage
    ) {
      return
    }

    if (
      result.items.some(
        (trade) =>
          trade.sellerId !== userId &&
          trade.buyerId !== userId,
      )
    ) {
      total.value = 0
      items.value = []

      errorMessage.value =
        '交易列表身份校验失败'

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
    if (version !== requestVersion) {
      return
    }

    items.value = []
    total.value = 0

    errorMessage.value = getErrorMessage(error)
  } finally {
    if (version === requestVersion) {
      loading.value = false
    }
  }
}

function changeFilter(
  filter: StatusFilter,
) {
  if (statusFilter.value === filter) {
    return
  }

  statusFilter.value = filter

  page.value = 1
  total.value = 0

  void loadTrades()
}

function changePage(
  targetPage: number,
) {
  if (
    loading.value ||
    targetPage < 1 ||
    targetPage > totalPages.value ||
    targetPage === page.value
  ) {
    return
  }

  page.value = targetPage

  void loadTrades()
}

function refreshTrades() {
  if (loading.value) return

  void loadTrades()
}

watch(
  () => authStore.user?.id,
  () => {
    page.value = 1
    total.value = 0
    items.value = []

    void loadTrades()
  },
  { immediate: true },
)

onUnmounted(() => {
  requestVersion++

  items.value = []
})
</script>

<template>
  <main class="page">
    <div class="container">
      <header class="header">
        <RouterLink to="/" class="brand">
          <span class="brand-icon">C</span>
          <span>CampusTrade</span>
        </RouterLink>

        <RouterLink to="/" class="text-link">
          返回首页
        </RouterLink>
      </header>

      <div class="page-heading">
        <div>
          <h1>我的交易</h1>

          <p>
            查看正式交易的履约进度及历史记录。
          </p>
        </div>

        <button
          type="button"
          class="secondary-button"
          :disabled="loading"
          @click="refreshTrades"
        >
          {{ loading ? '加载中...' : '刷新列表' }}
        </button>
      </div>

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
            active: statusFilter === filter.value,
          }"
          :aria-pressed="
            statusFilter === filter.value
          "
          @click="changeFilter(filter.value)"
        >
          {{ filter.label }}
        </button>
      </nav>

      <section
        v-if="loading"
        class="state-panel"
        role="status"
      >
        <h2>正在加载交易记录</h2>

        <p>请稍候...</p>
      </section>

      <section
        v-else-if="errorMessage"
        class="state-panel"
      >
        <h2>无法加载交易列表</h2>

        <p role="alert">
          {{ errorMessage }}
        </p>

        <button
          type="button"
          class="primary-button"
          @click="refreshTrades"
        >
          重新加载
        </button>
      </section>

      <section
        v-else-if="items.length === 0"
        class="state-panel"
      >
        <h2>{{ emptyMessage }}</h2>

        <p>
          正式交易建立后，
          可以在此查看履约及历史记录。
        </p>

        <RouterLink
          to="/products"
          class="primary-button"
        >
          浏览商品
        </RouterLink>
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
              <div class="trade-meta">
                <span>
                  交易 #{{ trade.tradeId }}
                </span>

                <span class="role-label">
                  {{ roleLabel(trade) }}
                </span>
              </div>

              <span
                class="status-label"
                :class="{
                  active:
                    trade.status === 'IN_PROGRESS',

                  completed:
                    trade.status === 'COMPLETED',

                  cancelled:
                    trade.status === 'CANCELLED',
                }"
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
                <span>交易建立时间</span>

                <strong>
                  {{ formatDate(trade.createdAt) }}
                </strong>
              </div>

              <template
                v-if="trade.status === 'IN_PROGRESS'"
              >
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

                <div class="confirmation-status">
                  <span>
                    我的确认状态：

                    <strong
                      :class="{
                        confirmed: myConfirmed(trade),
                      }"
                    >
                      {{
                        myConfirmed(trade)
                          ? '已确认'
                          : '尚未确认'
                      }}
                    </strong>
                  </span>

                  <span>
                    对方确认状态：

                    <strong
                      :class="{
                        confirmed:
                          counterpartyConfirmed(trade),
                      }"
                    >
                      {{
                        counterpartyConfirmed(trade)
                          ? '已确认'
                          : '尚未确认'
                      }}
                    </strong>
                  </span>
                </div>
              </template>

              <div
                v-else-if="
                  trade.status === 'COMPLETED'
                "
                class="info-row"
              >
                <span>交易完成时间</span>

                <strong>
                  {{ formatDate(trade.completedAt) }}
                </strong>
              </div>

              <template
                v-else-if="
                  trade.status === 'CANCELLED'
                "
              >
                <div class="info-row">
                  <span>交易取消时间</span>

                  <strong>
                    {{
                      formatDate(trade.cancelledAt)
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

            <footer class="card-footer">
              <RouterLink
                :to="{
                  name: 'trade-detail',
                  params: { id: trade.tradeId },
                }"
                class="detail-button"
              >
                {{
                  trade.status === 'IN_PROGRESS'
                    ? '查看履约详情'
                    : '查看交易记录'
                }}
              </RouterLink>
            </footer>
          </article>
        </section>

        <nav
          class="pagination"
          aria-label="交易列表分页"
        >
          <button
            type="button"
            class="secondary-button"
            :disabled="page <= 1 || loading"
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
              page >= totalPages || loading
            "
            @click="changePage(page + 1)"
          >
            下一页
          </button>
        </nav>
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
  width: min(920px, 100%);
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
  font-size: 21px;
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
  font-size: 14px;
  text-decoration: none;
}

.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 18px;
  padding: 34px 0 24px;
}

.page-heading h1 {
  margin: 0 0 10px;
  font-size: 30px;
}

.page-heading p {
  margin: 0;
  color: #64748b;
  font-size: 14px;
  line-height: 1.7;
}

.filter-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px;
  margin-bottom: 22px;
  border: 1px solid #e5eaf3;
  border-radius: 12px;
  background: white;
}

.filter-button {
  flex: 1;
  min-width: 65px;
  padding: 11px 15px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #64748b;
  font-size: 14px;
  cursor: pointer;
}

.filter-button:hover {
  background: #f8faff;
}

.filter-button.active {
  background: #eef2ff;
  color: #4169e1;
  font-weight: 650;
}

.list-heading {
  display: flex;
  justify-content: space-between;
  gap: 12px;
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

.trade-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  color: #64748b;
  font-size: 12px;
}

.role-label {
  padding-left: 10px;
  border-left: 1px solid #dce3ee;
}

.status-label {
  padding: 6px 10px;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 650;
}

.status-label.active {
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

.product-heading h2 {
  margin: 0;
  font-size: 19px;
  overflow-wrap: anywhere;
}

.price {
  color: #202536;
  font-size: 22px;
  white-space: nowrap;
}

.trade-information {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 15px;
  border-radius: 9px;
  background: #f8fafc;
}

.info-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 13px;
}

.info-row span {
  color: #64748b;
}

.info-row strong {
  color: #334155;
  font-weight: 500;
}

.confirmation-status {
  display: flex;
  flex-wrap: wrap;
  gap: 12px 24px;
  padding-top: 10px;
  border-top: 1px solid #e5eaf3;
  color: #64748b;
  font-size: 12px;
}

.confirmation-status strong {
  font-weight: 600;
}

.confirmation-status strong.confirmed {
  color: #16803c;
}

.card-footer {
  display: flex;
  justify-content: flex-end;
}

.primary-button,
.secondary-button,
.detail-button {
  display: inline-block;
  padding: 10px 16px;
  border: 1px solid transparent;
  border-radius: 8px;
  text-decoration: none;
  text-align: center;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}

.primary-button,
.detail-button {
  background: #4169e1;
  color: white;
}

.secondary-button {
  border-color: #dce3ee;
  background: white;
  color: #475569;
}

button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.state-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16px;
  padding: 42px 22px;
  border: 1px solid #e5eaf3;
  border-radius: 14px;
  background: white;
  text-align: center;
}

.state-panel h2 {
  margin: 0;
  font-size: 19px;
}

.state-panel p {
  margin: 0;
  color: #64748b;
  font-size: 14px;
  line-height: 1.7;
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
  margin: 22px 0 0;
  text-align: center;
  color: #94a3b8;
  font-size: 12px;
}

@media (max-width: 600px) {
  .container {
    padding: 0 16px 40px;
  }

  .page-heading h1 {
    font-size: 26px;
  }

  .trade-card {
    padding: 17px;
  }

  .filter-bar {
    gap: 3px;
  }

  .filter-button {
    padding: 10px 6px;
  }

  .confirmation-status {
    flex-direction: column;
    gap: 10px;
  }

  .detail-button {
    width: 100%;
  }
}
</style>