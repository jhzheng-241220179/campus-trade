<script setup lang="ts">
import {
  computed,
  onMounted,
  onUnmounted,
  ref,
  watch,
} from 'vue'

import type {
  TradeDetailResponse,
  TradeStatus,
} from '../api/trades'

const props = defineProps<{
  trade: TradeDetailResponse
  currentUserId: number
}>()

const currentTime = ref(Date.now())

let serverOffset = 0
let timer: number | undefined

const statusLabels: Record<TradeStatus, string> = {
  IN_PROGRESS: '履约中',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
}

const isSeller = computed(() => {
  return (
    props.currentUserId === props.trade.sellerId
  )
})

const roleLabel = computed(() => {
  return isSeller.value ? '卖家' : '买家'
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

// ================================================
// 时间解析及服务器时间校准
// ================================================

function parseServerTime(
  value: string,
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

function syncServerTime(
  value: string,
) {
  const timestamp =
    parseServerTime(value)

  if (timestamp !== null) {
    serverOffset =
      timestamp - Date.now()
  }

  currentTime.value =
    Date.now() + serverOffset
}

function formatDate(
  value: string,
): string {
  const timestamp =
    parseServerTime(value)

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

// ================================================
// 履约期限
// ================================================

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

// 每次父组件获得新的交易数据后，重新校准时间。
watch(
  () => props.trade.serverTime,
  syncServerTime,
  { immediate: true },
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

      <span class="status">
        {{ statusLabel }}
      </span>
    </div>

    <p class="description">
      {{
        isSeller
          ? '买家已接受交易邀请，正式交易已经建立。'
          : '你已成功接受交易邀请，请在履约期限内与卖家完成交易。'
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
        <strong>
          {{ formatDate(trade.createdAt) }}
        </strong>
      </div>

      <div class="info-row">
        <span>履约截止时间</span>
        <strong>
          {{ formatDate(trade.fulfillmentDeadline) }}
        </strong>
      </div>
    </div>

    <div
      v-if="trade.status === 'IN_PROGRESS'"
      class="countdown-panel"
      :class="{ expired }"
    >
      <span>履约剩余时间</span>

      <strong>
        {{ countdown }}
      </strong>
    </div>

    <p
      v-if="expired"
      class="notice warning"
    >
      履约期限已经结束，
      当前正式交易状态仍以服务器记录为准。
    </p>

    <p v-else class="notice">
      请在规定期限内完成线下交易。
      CampusTrade 暂不提供在线支付功能。
    </p>

    <p class="timezone">
      以上时间均为北京时间。
    </p>

    <div class="future-actions">
      <h3>履约管理</h3>

      <p>
        联系方式展示、履约确认、延期申请及
        交易取消功能将在后续开发阶段开放。
      </p>
    </div>

    <RouterLink
      to="/products"
      class="back-button"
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

.timezone {
  margin: 0;
  color: #64748b;
  font-size: 12px;
}

.future-actions {
  padding-top: 14px;
  border-top: 1px solid #cce7d4;
}

.future-actions h3 {
  margin: 0 0 8px;
  color: #166534;
  font-size: 14px;
}

.future-actions p {
  margin: 0;
  color: #64748b;
  font-size: 12px;
  line-height: 1.8;
}

.back-button {
  display: block;
  padding: 12px 18px;
  border-radius: 8px;
  background: #16803c;
  color: white;
  text-align: center;
  text-decoration: none;
  font-size: 14px;
  font-weight: 650;
}

.back-button:hover {
  background: #166534;
}
</style>