<script setup lang="ts">
import {
  computed,
  ref,
  watch,
  onUnmounted,
} from 'vue'

import { useRoute, useRouter } from 'vue-router'
import axios from 'axios'

import { negotiateTrade } from '../api/tradeNegotiation'
import { getMyTrade } from '../api/trades'

import type {
  NegotiationKind,
  NegotiationAction,
} from '../api/tradeNegotiation'

import type {
  TradeDetailResponse,
} from '../api/trades'

const props = defineProps<{
  trade: TradeDetailResponse
  currentUserId: number
}>()

const emit = defineEmits<{
  refresh: []
}>()

const route = useRoute()
const router = useRouter()

const submitting = ref(false)
const errorMessage = ref('')
const successMessage = ref('')

const localTrade = ref<TradeDetailResponse | null>(null)

let generation = 0
let disposed = false

const trade = computed(() => {
  return localTrade.value ?? props.trade
})

const isParticipant = computed(() => {
  return (
    props.currentUserId === trade.value.sellerId ||
    props.currentUserId === trade.value.buyerId
  )
})

const isActive = computed(() => {
  return trade.value.status === 'IN_PROGRESS'
})

const hasPendingRequest = computed(() => {
  return trade.value.pendingRequestType !== null
})

const isRequester = computed(() => {
  return (
    hasPendingRequest.value &&
    trade.value.pendingRequestBy === props.currentUserId
  )
})

const hasExtended = computed(() => {
  return trade.value.extendedAt !== null
})

const pendingKind = computed<NegotiationKind | null>(() => {
  switch (trade.value.pendingRequestType) {
    case 'EXTENSION':
      return 'extension'

    case 'CANCELLATION':
      return 'cancellation'

    default:
      return null
  }
})

const pendingLabel = computed(() => {
  if (pendingKind.value === 'extension') {
    return '延期'
  }

  if (pendingKind.value === 'cancellation') {
    return '取消'
  }

  return '协商'
})

const validPendingVersion = computed(() => {
  const version = trade.value.pendingRequestVersion

  return (
    version !== null &&
    Number.isSafeInteger(version) &&
    version > 0
  )
})

const canOperate = computed(() => {
  return (
    isParticipant.value &&
    isActive.value &&
    !submitting.value
  )
})

function parseTime(
  value: string | null,
): number | null {
  if (!value) return null

  const hasTimezone =
    /(?:Z|[+-]\d{2}:\d{2})$/.test(value)

  const timestamp = Date.parse(
    hasTimezone ? value : `${value}+08:00`,
  )

  return Number.isFinite(timestamp)
    ? timestamp
    : null
}

function formatDate(value: string | null): string {
  const timestamp = parseTime(value)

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

function getErrorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status

    if (status === 401) {
      return '登录已失效，请重新登录'
    }

    if (status === 403) {
      return '当前操作未获授权，请刷新交易详情'
    }

    if (status === 404) {
      return '交易不存在或当前用户无权访问'
    }

    if (status === 409) {
      return '交易或协商申请已经发生变化，请根据最新状态操作'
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

  return '协商操作失败，请查看最新交易状态后重试'
}

function confirmationMessage(
  kind: NegotiationKind,
  action: NegotiationAction,
): string {
  if (kind === 'extension') {
    switch (action) {
      case 'request':
        return (
          '确定申请延期48小时吗？' +
          '对方同意后，原履约截止时间将增加48小时。'
        )

      case 'accept':
        return (
          '确定同意延期吗？' +
          '本次交易只能成功延期一次。'
        )

      case 'reject':
        return '确定拒绝本次延期申请吗？'

      case 'withdraw':
        return '确定撤回本次延期申请吗？'
    }
  }

  switch (action) {
    case 'request':
      return (
        '确定申请取消交易吗？' +
        '只有对方同意后，交易才会取消。'
      )

    case 'accept':
      return (
        '确定同意取消交易吗？' +
        '交易将永久结束，商品将下架，' +
        '已有履约确认记录仍然保留。'
      )

    case 'reject':
      return '确定拒绝取消申请并继续履约吗？'

    case 'withdraw':
      return '确定撤回本次取消申请吗？'
  }
}

function operationSuccessMessage(
  kind: NegotiationKind,
  action: NegotiationAction,
): string {
  const label =
    kind === 'extension' ? '延期' : '取消'

  switch (action) {
    case 'request':
      return `${label}申请已提交，等待对方处理`

    case 'accept':
      return kind === 'extension'
        ? '延期成功，履约期限已增加48小时'
        : '双方已同意取消，本次交易已经结束'

    case 'reject':
      return `已拒绝${label}申请`

    case 'withdraw':
      return `已撤回${label}申请`
  }
}

function isCurrent(
  version: number,
  tradeId: number,
  userId: number,
): boolean {
  return (
    !disposed &&
    generation === version &&
    props.trade.tradeId === tradeId &&
    props.currentUserId === userId
  )
}

async function synchronizeTrade(
  tradeId: number,
  userId: number,
  version: number,
) {
  const result = await getMyTrade(tradeId)

  if (!isCurrent(version, tradeId, userId)) {
    return
  }

  const latest = result.trade

  if (
    latest.tradeId !== tradeId ||
    (
      latest.sellerId !== userId &&
      latest.buyerId !== userId
    )
  ) {
    throw new Error('交易身份校验失败')
  }

  localTrade.value = latest

  emit('refresh')
}

async function submitNegotiation(
  kind: NegotiationKind,
  action: NegotiationAction,
) {
  if (!canOperate.value) return

  let requestVersion: number | undefined

  if (action === 'request') {
    if (hasPendingRequest.value) return

    if (
      kind === 'extension' &&
      hasExtended.value
    ) {
      return
    }
  } else {
    if (
      pendingKind.value !== kind ||
      !validPendingVersion.value
    ) {
      return
    }

    if (
      action === 'withdraw' &&
      !isRequester.value
    ) {
      return
    }

    if (
      (
        action === 'accept' ||
        action === 'reject'
      ) &&
      isRequester.value
    ) {
      return
    }

    requestVersion =
      trade.value.pendingRequestVersion ?? undefined
  }

  const confirmed = window.confirm(
    confirmationMessage(kind, action),
  )

  if (!confirmed) return

  const tradeId = trade.value.tradeId
  const userId = props.currentUserId
  const version = ++generation

  submitting.value = true

  errorMessage.value = ''
  successMessage.value = ''

  try {
    await negotiateTrade(
      tradeId,
      kind,
      action,
      requestVersion,
    )

    if (!isCurrent(version, tradeId, userId)) {
      return
    }

    successMessage.value =
      operationSuccessMessage(kind, action)

    if (route.name !== 'trade-detail') {
      await router.push({
        name: 'trade-detail',
        params: { id: tradeId },
      })

      return
    }

    await synchronizeTrade(
      tradeId,
      userId,
      version,
    )
  } catch (error) {
    if (!isCurrent(version, tradeId, userId)) {
      return
    }

    errorMessage.value = getErrorMessage(error)

    try {
      if (route.name !== 'trade-detail') {
        await router.push({
          name: 'trade-detail',
          params: { id: tradeId },
        })
      } else {
        await synchronizeTrade(
          tradeId,
          userId,
          version,
        )
      }
    } catch {
      if (isCurrent(version, tradeId, userId)) {
        localTrade.value = null

        errorMessage.value +=
          '；最新状态加载失败，请重新加载交易页面。'

        emit('refresh')
      }
    }
  } finally {
    if (isCurrent(version, tradeId, userId)) {
      submitting.value = false
    }
  }
}

watch(
  () => props.trade,
  () => {
    localTrade.value = null
  },
)

watch(
  [
    () => props.trade.tradeId,
    () => props.currentUserId,
  ],
  () => {
    generation++

    localTrade.value = null

    submitting.value = false
    errorMessage.value = ''
    successMessage.value = ''
  },
)

onUnmounted(() => {
  disposed = true
  generation++
  localTrade.value = null
})
</script>

<template>
  <section
    v-if="isActive && isParticipant"
    class="negotiation-panel"
  >
    <h3>交易协商</h3>

    <p
      v-if="hasExtended"
      class="extension-record"
    >
      本次交易已成功延期48小时，
      不可再次申请延期。
    </p>

    <template v-if="hasPendingRequest">
      <div class="request-card">
        <strong>
          {{
            isRequester
              ? `你已发起${pendingLabel}申请`
              : `对方发起了${pendingLabel}申请`
          }}
        </strong>

        <p class="muted">
          申请时间：
          {{ formatDate(trade.pendingRequestedAt) }}
        </p>

        <p
          v-if="pendingKind === 'extension'"
          class="muted"
        >
          对方同意后，原履约截止时间将增加48小时。
        </p>

        <p
          v-else-if="pendingKind === 'cancellation'"
          class="muted"
        >
          对方同意后，本次交易将结束，
          商品将下架，已有履约记录仍然保留。
        </p>

        <p class="muted">
          协商期间，原履约期限仍然有效。
        </p>
      </div>

      <template v-if="pendingKind">
        <button
          v-if="isRequester"
          type="button"
          class="secondary-button"
          :disabled="
            !canOperate ||
            !validPendingVersion
          "
          @click="
            submitNegotiation(
              pendingKind,
              'withdraw',
            )
          "
        >
          撤回{{ pendingLabel }}申请
        </button>

        <div
          v-else
          class="action-row"
        >
          <button
            type="button"
            :class="
              pendingKind === 'cancellation'
                ? 'danger-button'
                : 'primary-button'
            "
            :disabled="
              !canOperate ||
              !validPendingVersion
            "
            @click="
              submitNegotiation(
                pendingKind,
                'accept',
              )
            "
          >
            同意{{ pendingLabel }}
          </button>

          <button
            type="button"
            class="secondary-button"
            :disabled="
              !canOperate ||
              !validPendingVersion
            "
            @click="
              submitNegotiation(
                pendingKind,
                'reject',
              )
            "
          >
            拒绝{{ pendingLabel }}
          </button>
        </div>
      </template>

      <p
        v-if="
          !pendingKind ||
          !validPendingVersion
        "
        class="error-message"
      >
        当前申请信息不完整，请刷新交易详情。
      </p>
    </template>

    <template v-else>
      <p class="muted">
        当前没有待处理的协商申请。
      </p>

      <div class="action-row">
        <button
          v-if="!hasExtended"
          type="button"
          class="secondary-button"
          :disabled="!canOperate"
          @click="
            submitNegotiation(
              'extension',
              'request',
            )
          "
        >
          申请延期48小时
        </button>

        <button
          type="button"
          class="outline-danger-button"
          :disabled="!canOperate"
          @click="
            submitNegotiation(
              'cancellation',
              'request',
            )
          "
        >
          申请取消交易
        </button>
      </div>
    </template>

    <p
      v-if="submitting"
      class="muted"
      role="status"
    >
      正在处理协商请求...
    </p>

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
  </section>
</template>

<style scoped>
.negotiation-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px;
  border: 1px solid #d8eadf;
  border-radius: 9px;
  background: white;
}

.negotiation-panel h3 {
  margin: 0;
  color: #166534;
  font-size: 15px;
}

.request-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 15px;
  border: 1px solid #dbe5df;
  border-radius: 8px;
  background: #f8faf9;
}

.request-card strong {
  color: #334155;
  font-size: 14px;
}

.action-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.action-row button {
  flex: 1;
  min-width: 110px;
}

.primary-button,
.secondary-button,
.danger-button,
.outline-danger-button {
  padding: 11px 14px;
  border: 1px solid transparent;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.primary-button {
  background: #16803c;
  color: white;
}

.secondary-button {
  background: white;
  border-color: #b7e0c5;
  color: #166534;
}

.danger-button {
  background: #b91c1c;
  color: white;
}

.outline-danger-button {
  background: white;
  border-color: #fecaca;
  color: #b91c1c;
}

button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.muted {
  margin: 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.8;
}

.extension-record,
.success-message,
.error-message {
  margin: 0;
  padding: 12px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.8;
}

.extension-record,
.success-message {
  background: #f0fdf4;
  color: #166534;
}

.error-message {
  background: #fef2f2;
  color: #b91c1c;
}
</style>