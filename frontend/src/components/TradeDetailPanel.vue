<script setup lang="ts">
import {
  computed,
  onMounted,
  onUnmounted,
  ref,
  watch,
} from 'vue'

import { useRoute, useRouter } from 'vue-router'
import axios from 'axios'

import { confirmTrade } from '../api/trades'

import TradeNegotiationPanel
  from './TradeNegotiationPanel.vue'

import type {
  TradeDetailResponse,
  TradeStatus,
  TradeCancellationReason,
} from '../api/trades'

import type { ContactType } from '../api/profile'

const props = defineProps<{
  trade: TradeDetailResponse
  currentUserId: number
}>()

const emit = defineEmits<{
  refresh: []
}>()

const route = useRoute()
const router = useRouter()

const currentTime = ref(Date.now())

const submitting = ref(false)
const errorMessage = ref('')
const successMessage = ref('')

let serverOffset = 0
let timer: number | undefined

const statusLabels: Record<TradeStatus, string> = {
  IN_PROGRESS: '履约中',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
}

const contactLabels: Record<ContactType, string> = {
  QQ: 'QQ',
  WECHAT: '微信',
  EMAIL: '邮箱',
}

const cancellationLabels:
  Record<TradeCancellationReason, string> = {
    MUTUAL_AGREEMENT: '双方协商取消',
    TIMEOUT: '履约超时',
    ADMIN_CANCELLED: '管理员主动取消',
    ADMIN_OFF_SHELF: '管理员强制下架商品',
    ACCOUNT_BANNED: '交易参与者被封禁',
  }

const isSeller = computed(() => {
  return props.currentUserId === props.trade.sellerId
})

const isBuyer = computed(() => {
  return props.currentUserId === props.trade.buyerId
})

const isParticipant = computed(() => {
  return isSeller.value || isBuyer.value
})

const isActive = computed(() => {
  return props.trade.status === 'IN_PROGRESS'
})

const roleLabel = computed(() => {
  if (isSeller.value) return '卖家'
  if (isBuyer.value) return '买家'

  return '非交易参与者'
})

const statusLabel = computed(() => {
  return statusLabels[props.trade.status]
})

const priceLabel = computed(() => {
  const price = Number(props.trade.price)

  return Number.isFinite(price)
    ? `¥ ${price.toFixed(2)}`
    : '价格待确认'
})

const myConfirmedAt = computed(() => {
  return isSeller.value
    ? props.trade.sellerConfirmedAt
    : props.trade.buyerConfirmedAt
})

const counterpartyConfirmedAt = computed(() => {
  return isSeller.value
    ? props.trade.buyerConfirmedAt
    : props.trade.sellerConfirmedAt
})

const hasCounterpartyContact = computed(() => {
  return (
    isActive.value &&
    isParticipant.value &&
    Boolean(props.trade.counterpartyContactType) &&
    Boolean(props.trade.counterpartyContactValue)
  )
})

// 时间解析及服务器时间校准

function parseServerTime(
  value: string | null,
): number | null {
  if (!value) {
    return null
  }

  const hasTimezone =
    /(?:Z|[+-]\d{2}:\d{2})$/.test(value)

  const timestamp = Date.parse(
    hasTimezone ? value : `${value}+08:00`,
  )

  return Number.isFinite(timestamp)
    ? timestamp
    : null
}

function syncServerTime(value: string) {
  const timestamp = parseServerTime(value)

  if (timestamp !== null) {
    serverOffset = timestamp - Date.now()
  }

  currentTime.value = Date.now() + serverOffset
}

function formatDate(value: string | null): string {
  const timestamp = parseServerTime(value)

  if (timestamp === null) {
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

// 履约期限

const deadlineTimestamp = computed(() => {
  return parseServerTime(
    props.trade.fulfillmentDeadline,
  )
})

const remainingSeconds = computed(() => {
  const deadline = deadlineTimestamp.value

  if (deadline === null) {
    return 0
  }

  return Math.max(
    0,
    Math.ceil(
      (deadline - currentTime.value) / 1000,
    ),
  )
})

const expired = computed(() => {
  return (
    isActive.value &&
    deadlineTimestamp.value !== null &&
    remainingSeconds.value === 0
  )
})

const countdown = computed(() => {
  if (deadlineTimestamp.value === null) {
    return '--:--:--'
  }

  const total = remainingSeconds.value

  const days = Math.floor(total / 86400)

  const hours =
    Math.floor((total % 86400) / 3600)

  const minutes =
    Math.floor((total % 3600) / 60)

  const seconds = total % 60

  const pad = (value: number) =>
    String(value).padStart(2, '0')

  const time =
    `${pad(hours)}:` +
    `${pad(minutes)}:` +
    `${pad(seconds)}`

  return days > 0
    ? `${days}天 ${time}`
    : time
})

const canConfirm = computed(() => {
  return (
    isParticipant.value &&
    isActive.value &&
    deadlineTimestamp.value !== null &&
    !expired.value &&
    !myConfirmedAt.value &&
    !submitting.value
  )
})

function getErrorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status

    if (status === 401) {
      return '登录已失效，请重新登录'
    }

    if (status === 403) {
      return '当前操作未获授权，请刷新页面后重试'
    }

    if (status === 404) {
      return '交易不存在或当前用户无权访问'
    }

    if (status === 409) {
      return '交易状态已发生变化，请查看最新交易详情'
    }

    const message = error.response?.data?.message

    if (
      status === 400 &&
      typeof message === 'string' &&
      message
    ) {
      return message
    }
  }

  return '履约确认请求失败，请查看最新交易状态后重试'
}

// 确认履约

async function submitConfirmation() {
  if (!canConfirm.value) return

  const confirmed = window.confirm(
    '请确认双方已经实际完成线下商品交付及付款。' +
    '履约确认提交后不可撤销，确定继续吗？',
  )

  if (!confirmed) return

  const tradeId = props.trade.tradeId
  const userId = props.currentUserId

  submitting.value = true

  errorMessage.value = ''
  successMessage.value = ''

  try {
    const result = await confirmTrade(tradeId)

    if (
      props.trade.tradeId !== tradeId ||
      props.currentUserId !== userId
    ) {
      return
    }

    successMessage.value =
      result.status === 'COMPLETED'
        ? '双方均已确认，交易完成'
        : '履约确认成功，等待交易对方确认'

    if (route.name !== 'trade-detail') {
      await router.push({
        name: 'trade-detail',
        params: { id: tradeId },
      })
    } else {
      emit('refresh')
    }
  } catch (error) {
    if (
      props.trade.tradeId !== tradeId ||
      props.currentUserId !== userId
    ) {
      return
    }

    errorMessage.value = getErrorMessage(error)

    if (
      axios.isAxiosError(error) &&
      (
        error.response?.status === 409 ||
        error.response?.status === 404
      )
    ) {
      if (route.name !== 'trade-detail') {
        await router.push({
          name: 'trade-detail',
          params: { id: tradeId },
        })
      } else {
        emit('refresh')
      }
    } else {
      emit('refresh')
    }
  } finally {
    submitting.value = false
  }
}

watch(
  () => props.trade.serverTime,
  syncServerTime,
  { immediate: true },
)

watch(
  [
    () => props.trade.tradeId,
    () => props.currentUserId,
  ],
  () => {
    errorMessage.value = ''
    successMessage.value = ''
  },
)

onMounted(() => {
  timer = window.setInterval(() => {
    currentTime.value =
      Date.now() + serverOffset
  }, 1000)
})

onUnmounted(() => {
  if (timer !== undefined) {
    window.clearInterval(timer)
  }
})
</script>

<template>
  <section class="trade-panel">
    <div class="heading">
      <h2>正式交易</h2>

      <span
        class="status"
        :class="{ cancelled: trade.status === 'CANCELLED' }"
      >
        {{ statusLabel }}
      </span>
    </div>

    <p class="description">
      {{
        trade.status === 'COMPLETED'
          ? '双方均已确认履约，本次交易已经完成。'
          : trade.status === 'CANCELLED'
            ? '本次交易已经取消，历史记录仍然保留。'
            : '请在履约期限内与交易对方完成线下交易。'
      }}
    </p>

    <div class="trade-information">
      <div class="info-row">
        <span>交易编号</span>
        <strong>#{{ trade.tradeId }}</strong>
      </div>

      <div class="info-row">
        <span>我的身份</span>
        <strong>{{ roleLabel }}</strong>
      </div>

      <div class="info-row">
        <span>交易价格</span>
        <strong>{{ priceLabel }}</strong>
      </div>

      <div class="info-row">
        <span>交易建立时间</span>
        <strong>{{ formatDate(trade.createdAt) }}</strong>
      </div>

      <div class="info-row">
        <span>履约截止时间</span>
        <strong>
          {{ formatDate(trade.fulfillmentDeadline) }}
        </strong>
      </div>

      <div
        v-if="trade.extendedAt"
        class="info-row"
      >
        <span>延期记录</span>
        <strong>已延期48小时</strong>
      </div>
    </div>

    <div
      v-if="isActive"
      class="countdown-panel"
      :class="{ expired }"
    >
      <span>履约剩余时间</span>
      <strong>{{ countdown }}</strong>
    </div>

    <p
      v-if="expired"
      class="notice warning"
    >
      履约期限已经结束，请等待系统处理。
      当前正式交易状态仍以服务器记录为准。
    </p>

    <section
      v-if="isActive && isParticipant"
      class="section-card"
    >
      <h3>交易对方联系方式</h3>

      <div
        v-if="
          hasCounterpartyContact &&
          trade.counterpartyContactType
        "
        class="contact-box"
      >
        <span>
          {{ contactLabels[trade.counterpartyContactType] }}
        </span>

        <strong>
          {{ trade.counterpartyContactValue }}
        </strong>
      </div>

      <p v-else class="muted">
        对方暂未设置可用的联系方式。
      </p>

      <RouterLink
        to="/profile"
        class="text-link"
      >
        设置或修改我的联系方式
      </RouterLink>

      <p class="muted">
        联系方式仅限交易参与者在正式交易期间查看。
      </p>
    </section>

    <section class="section-card">
      <h3>履约确认状态</h3>

      <div class="confirmation-row">
        <span>卖家确认</span>

        <div>
          <strong
            :class="{
              confirmed: trade.sellerConfirmedAt,
            }"
          >
            {{
              trade.sellerConfirmedAt
                ? '已确认'
                : '尚未确认'
            }}
          </strong>

          <small v-if="trade.sellerConfirmedAt">
            {{ formatDate(trade.sellerConfirmedAt) }}
          </small>
        </div>
      </div>

      <div class="confirmation-row">
        <span>买家确认</span>

        <div>
          <strong
            :class="{
              confirmed: trade.buyerConfirmedAt,
            }"
          >
            {{
              trade.buyerConfirmedAt
                ? '已确认'
                : '尚未确认'
            }}
          </strong>

          <small v-if="trade.buyerConfirmedAt">
            {{ formatDate(trade.buyerConfirmedAt) }}
          </small>
        </div>
      </div>
    </section>

    <section
      v-if="isActive && isParticipant"
      class="section-card"
    >
      <h3>履约管理</h3>

      <p
        v-if="myConfirmedAt"
        class="notice"
      >
        你已确认履约。

        {{
          counterpartyConfirmedAt
            ? '交易状态正在更新。'
            : '正在等待交易对方确认。'
        }}
      </p>

      <template v-else>
        <p class="muted">
          请在实际完成商品交付和付款后再确认。
          履约确认提交后不可撤销。
        </p>

        <button
          type="button"
          class="primary-button"
          :disabled="!canConfirm"
          @click="submitConfirmation"
        >
          {{ submitting ? '正在提交...' : '确认履约' }}
        </button>
      </template>

      <p class="muted">
        CampusTrade 暂不提供在线支付功能。
      </p>
    </section>
    <TradeNegotiationPanel
    v-if="
      isActive &&
      isParticipant &&
      !expired &&
      deadlineTimestamp !== null
    "
    :trade="trade"
    :current-user-id="currentUserId"
    @refresh="emit('refresh')"
  />
    <section
      v-if="trade.status === 'COMPLETED'"
      class="section-card"
    >
      <h3>交易结果</h3>

      <p class="notice">
        交易已完成，商品已售出。
      </p>

      <div class="info-row">
        <span>完成时间</span>
        <strong>
          {{ formatDate(trade.completedAt) }}
        </strong>
      </div>
    </section>

    <section
      v-if="trade.status === 'CANCELLED'"
      class="section-card"
    >
      <h3>取消记录</h3>

      <div class="info-row">
        <span>取消时间</span>
        <strong>
          {{ formatDate(trade.cancelledAt) }}
        </strong>
      </div>

      <div class="info-row">
        <span>取消原因</span>
        <strong>
          {{
            trade.cancellationReason
              ? cancellationLabels[trade.cancellationReason]
              : '暂无原因信息'
          }}
        </strong>
      </div>

      <p
        v-if="trade.cancellationDetail"
        class="muted"
      >
        {{ trade.cancellationDetail }}
      </p>
    </section>

    <p
      v-if="errorMessage"
      class="notice warning"
      role="alert"
    >
      {{ errorMessage }}
    </p>

    <p
      v-if="successMessage"
      class="notice"
      role="status"
    >
      {{ successMessage }}
    </p>

    <p class="timezone">
      以上时间均为北京时间。
    </p>

    <RouterLink
      v-if="route.name !== 'trade-detail'"
      :to="{
        name: 'trade-detail',
        params: { id: trade.tradeId },
      }"
      class="back-button"
    >
      查看完整交易详情
    </RouterLink>

    <RouterLink
      to="/products"
      class="secondary-button"
    >
      返回商品列表
    </RouterLink>
  </section>
</template>

<style scoped>
.trade-panel {
  display: flex;
  flex-direction: column;
  gap: 15px;
  padding: 20px;
  border: 1px solid #b7e0c5;
  border-radius: 12px;
  background: #f0fdf4;
}

.heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}

.heading h2 {
  margin: 0;
  color: #166534;
  font-size: 18px;
}

.status {
  padding: 6px 10px;
  border-radius: 6px;
  background: #dcfce7;
  color: #16803c;
  font-size: 12px;
  font-weight: 650;
}

.status.cancelled {
  background: #f1f5f9;
  color: #64748b;
}

.description {
  margin: 0;
  color: #52745e;
  font-size: 13px;
  line-height: 1.8;
}

.trade-information {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.info-row {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 12px;
  border-radius: 8px;
  background: white;
  font-size: 13px;
}

.info-row span {
  color: #64748b;
}

.info-row strong {
  color: #166534;
  font-size: 13px;
  overflow-wrap: anywhere;
}

.countdown-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border-radius: 8px;
  background: white;
}

.countdown-panel span {
  color: #64748b;
  font-size: 13px;
}

.countdown-panel strong {
  color: #16803c;
  font-size: 28px;
  font-variant-numeric: tabular-nums;
}

.countdown-panel.expired strong {
  color: #b91c1c;
}

.section-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border: 1px solid #d8eadf;
  border-radius: 9px;
  background: white;
}

.section-card h3 {
  margin: 0;
  color: #166534;
  font-size: 15px;
}

.contact-box {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px;
  border-radius: 8px;
  background: #f0fdf4;
  font-size: 14px;
  overflow-wrap: anywhere;
}

.contact-box span {
  color: #64748b;
  font-size: 12px;
}

.contact-box strong {
  color: #166534;
}

.confirmation-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 0;
  border-bottom: 1px solid #edf2ef;
  font-size: 13px;
}

.confirmation-row:last-child {
  border-bottom: 0;
}

.confirmation-row > div {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 5px;
}

.confirmation-row strong {
  color: #64748b;
}

.confirmation-row strong.confirmed {
  color: #16803c;
}

.confirmation-row small {
  color: #64748b;
  font-size: 12px;
}

.notice {
  margin: 0;
  padding: 12px;
  border-radius: 8px;
  background: #dcfce7;
  color: #52745e;
  font-size: 13px;
  line-height: 1.8;
}

.notice.warning {
  color: #b91c1c;
  background: #fef2f2;
}

.muted {
  margin: 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.8;
  overflow-wrap: anywhere;
}

.timezone {
  margin: 0;
  color: #64748b;
  font-size: 12px;
}

.text-link {
  color: #16803c;
  font-size: 13px;
  text-decoration: none;
}

.primary-button,
.back-button,
.secondary-button {
  display: block;
  padding: 12px 18px;
  border-radius: 8px;
  text-align: center;
  text-decoration: none;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
}

.primary-button,
.back-button {
  border: 0;
  background: #16803c;
  color: white;
}

.primary-button:hover:not(:disabled),
.back-button:hover {
  background: #166534;
}

.secondary-button {
  border: 1px solid #b7e0c5;
  background: white;
  color: #166534;
}

.primary-button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
</style>