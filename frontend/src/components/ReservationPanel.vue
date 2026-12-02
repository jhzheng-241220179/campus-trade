<script setup lang="ts">
import {
  computed,
  onMounted,
  onUnmounted,
  ref,
  watch,
} from 'vue'

import { useRoute } from 'vue-router'
import axios from 'axios'

import { useAuthStore } from '../stores/auth'

import {
  getReservation,
  createReservation,
  cancelReservation,
} from '../api/reservations'

import {
  startMatching,
  acceptInvitation,
  declineInvitation,
} from '../api/trades'

import type {
  ReservationResponse,
  ReservationStatus,
} from '../api/reservations'

import type {
  TradeDecisionResponse,
} from '../api/trades'

const props = defineProps<{
  productId: number
  sellerId: number
}>()

const route = useRoute()
const authStore = useAuthStore()

const reservation =
  ref<ReservationResponse | null>(null)

const acceptedTrade =
  ref<TradeDecisionResponse | null>(null)

const loading = ref(false)
const submitting = ref(false)

const errorMessage = ref('')
const successMessage = ref('')

const currentTime = ref(Date.now())

// 服务器时间与浏览器时间的偏移量。
let serverOffset = 0

let timer: number | undefined

let requestVersion = 0
let lastRefreshAt = 0

const NORMAL_REFRESH_INTERVAL = 15000
const MATCHING_REFRESH_INTERVAL = 3000

const isSeller = computed(
  () => authStore.user?.id === props.sellerId,
)

const statusLabels: Record<
  ReservationStatus,
  string
> = {
  ACTIVE: '预约成功，等待后续安排',
  INVITED: '已获得交易邀请',
  ACCEPTED: '已接受交易邀请',
  DECLINED: '已拒绝交易邀请',
  EXPIRED: '交易邀请已过期',
  CANCELLED: '已取消预约',
}

// ================================================
// 服务器时间及倒计时
// ================================================

// 后端预约时间统一使用北京时间。
// LocalDateTime 本身不包含时区。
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

function syncServerTime(
  serverTime: string,
) {
  const timestamp =
    parseServerTime(serverTime)

  if (timestamp !== null) {
    serverOffset = timestamp - Date.now()
  }

  currentTime.value =
    Date.now() + serverOffset
}

function applyResponse(
  result: ReservationResponse,
) {
  reservation.value = result

  syncServerTime(result.serverTime)

  lastRefreshAt = Date.now()
}

function isBeforeDeadline(
  deadline: string | null,
): boolean {
  const timestamp =
    parseServerTime(deadline)

  return (
    timestamp !== null &&
    currentTime.value < timestamp
  )
}

function formatCountdown(
  deadline: string | null,
): string {
  const timestamp =
    parseServerTime(deadline)

  if (timestamp === null) {
    return '--:--'
  }

  const seconds = Math.max(
    0,
    Math.ceil(
      (timestamp - currentTime.value) / 1000,
    ),
  )

  const hours = Math.floor(seconds / 3600)

  const minutes =
    Math.floor((seconds % 3600) / 60)

  const remainingSeconds = seconds % 60

  const pad = (value: number) =>
    String(value).padStart(2, '0')

  if (hours > 0) {
    return (
      `${pad(hours)}:` +
      `${pad(minutes)}:` +
      `${pad(remainingSeconds)}`
    )
  }

  return `${pad(minutes)}:${pad(remainingSeconds)}`
}

function formatServerDate(
  value: string | null,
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
// 当前预约及交易匹配阶段
// ================================================

const phase = computed(() => {
  if (acceptedTrade.value) {
    return 'COMPLETED'
  }

  const data = reservation.value

  if (!data || !data.roundId) {
    return 'IDLE'
  }

  if (data.roundStatus === 'CANCELLED') {
    return 'CANCELLED'
  }

  if (data.roundStatus === 'COMPLETED') {
    return 'COMPLETED'
  }

  if (data.roundStatus === 'MATCHING') {
    return 'MATCHING'
  }

  const sellerDeadline = parseServerTime(
    data.sellerResponseDeadline,
  )

  if (
    sellerDeadline !== null &&
    currentTime.value >= sellerDeadline
  ) {
    return 'TIMEOUT'
  }

  const coolingDeadline = parseServerTime(
    data.coolingEndsAt,
  )

  if (
    data.roundStatus === 'FROZEN' ||
    (
      coolingDeadline !== null &&
      currentTime.value >= coolingDeadline
    )
  ) {
    return 'FROZEN'
  }

  const priorityDeadline = parseServerTime(
    data.priorityEndsAt,
  )

  if (
    priorityDeadline !== null &&
    currentTime.value < priorityDeadline
  ) {
    return 'PRIORITY'
  }

  return 'COOLING'
})

const phaseLabel = computed(() => {
  switch (phase.value) {
    case 'IDLE':
      return '等待首次预约'

    case 'PRIORITY':
      return '首位买家优先期'

    case 'COOLING':
      return '动态加权抽签期'

    case 'FROZEN':
      return '预约已截止，等待卖家响应'

    case 'MATCHING':
      return '交易匹配中'

    case 'COMPLETED':
      return '交易匹配已完成'

    case 'CANCELLED':
      return '预约轮次已结束'

    case 'TIMEOUT':
      return '卖家响应期限已结束'

    default:
      return '预约状态待确认'
  }
})

const countdownLabel = computed(() => {
  switch (phase.value) {
    case 'PRIORITY':
      return '首位买家优先期剩余'

    case 'COOLING':
      return '距离预约截止'

    case 'FROZEN':
      return '卖家响应剩余'

    case 'MATCHING':
      return '整体交易匹配剩余'

    default:
      return ''
  }
})

const countdown = computed(() => {
  const data = reservation.value

  if (!data) {
    return ''
  }

  switch (phase.value) {
    case 'PRIORITY':
      return formatCountdown(
        data.priorityEndsAt,
      )

    case 'COOLING':
      return formatCountdown(
        data.coolingEndsAt,
      )

    case 'FROZEN':
      return formatCountdown(
        data.sellerResponseDeadline,
      )

    case 'MATCHING':
      return formatCountdown(
        data.matchingDeadline,
      )

    default:
      return ''
  }
})

// ================================================
// 个人预约状态与候补排名
// ================================================

const reservationStatusLabel = computed(() => {
  const status =
    reservation.value?.reservationStatus

  return status
    ? statusLabels[status]
    : ''
})

const showQueuePosition = computed(() => {
  const data = reservation.value

  if (!data || isSeller.value) {
    return false
  }

  const validCandidate =
    data.reservationStatus === 'ACTIVE' ||
    data.reservationStatus === 'INVITED'

  return (
    validCandidate &&
    (
      phase.value === 'PRIORITY' ||
      phase.value === 'COOLING' ||
      phase.value === 'FROZEN' ||
      phase.value === 'MATCHING'
    )
  )
})

const waitingForFirstDraw = computed(() => {
  const data = reservation.value

  return (
    !!data &&
    (
      phase.value === 'COOLING' ||
      phase.value === 'FROZEN'
    ) &&
    data.drawVersion === 0
  )
})

const queuePositionLabel = computed(() => {
  const data = reservation.value

  if (!data || waitingForFirstDraw.value) {
    return '等待首次抽签'
  }

  if (
    data.queuePosition === null ||
    data.queuePosition <= 0
  ) {
    return '等待排名更新'
  }

  return `第 ${data.queuePosition} 位`
})

const firstCandidateDescription =
  computed(() => {
    if (
      reservation.value?.reservationStatus
      === 'INVITED'
    ) {
      return '你已收到交易邀请，请在规定时间内响应。'
    }

    if (phase.value === 'MATCHING') {
      return '当前处于第一候选位置，等待邀请状态同步。'
    }

    return '当前处于第一候选位置，等待卖家后续响应。'
  })

const queueDescription = computed(() => {
  if (waitingForFirstDraw.value) {
    return '优先期已结束，正在等待首次抽签结果同步。'
  }

  switch (phase.value) {
    case 'PRIORITY':
      return '优先期内按预约先后顺序排列。'

    case 'COOLING':
      return '新买家加入时重新抽签，当前排名可能变化。'

    case 'FROZEN':
      return '停止接受新预约，其他买家退出时排名依次顺延。'

    case 'MATCHING':
      if (
        reservation.value?.reservationStatus
        === 'INVITED'
      ) {
        return '接受邀请后将建立正式交易。'
      }

      return (
        '当前匹配队列已冻结。' +
        '若前面的候选买家退出，排名将依次顺延。'
      )

    default:
      return ''
  }
})

const showDrawVersion = computed(() => {
  return (
    reservation.value?.drawVersion != null &&
    (
      phase.value === 'PRIORITY' ||
      phase.value === 'COOLING' ||
      phase.value === 'FROZEN' ||
      phase.value === 'MATCHING'
    )
  )
})

const drawVersionLabel = computed(() => {
  const version =
    reservation.value?.drawVersion

  if (version == null) {
    return '暂无抽签记录'
  }

  if (version === 0) {
    return waitingForFirstDraw.value
      ? '等待首次抽签'
      : '尚未随机抽签'
  }

  return `第 ${version} 次抽签`
})

// ================================================
// 交易邀请状态及倒计时
// ================================================

const hasInvitation = computed(() => {
  return (
    !isSeller.value &&
    phase.value === 'MATCHING' &&
    reservation.value?.reservationStatus
      === 'INVITED'
  )
})

const invitationExpired = computed(() => {
  const data = reservation.value

  if (!data) {
    return true
  }

  return (
    !isBeforeDeadline(data.invitationDeadline) ||
    !isBeforeDeadline(data.matchingDeadline)
  )
})

const invitationCountdown = computed(() => {
  const data = reservation.value

  if (!data) {
    return '--:--'
  }

  const invitationDeadline =
    parseServerTime(
      data.invitationDeadline,
    )

  const matchingDeadline =
    parseServerTime(
      data.matchingDeadline,
    )

  if (
    invitationDeadline === null ||
    matchingDeadline === null
  ) {
    return '--:--'
  }

  const effectiveDeadline = Math.min(
    invitationDeadline,
    matchingDeadline,
  )

  return formatCountdown(
    new Date(effectiveDeadline).toISOString(),
  )
})

// ================================================
// 操作权限
// ================================================

const canReserve = computed(() => {
  return (
    authStore.isAuthenticated &&
    !isSeller.value &&
    reservation.value?.canReserve === true &&
    (
      phase.value === 'IDLE' ||
      phase.value === 'PRIORITY' ||
      phase.value === 'COOLING'
    )
  )
})

const canCancel = computed(() => {
  const data = reservation.value

  return (
    authStore.isAuthenticated &&
    !isSeller.value &&
    data?.canCancel === true &&
    data.reservationId !== null &&
    isBeforeDeadline(
      data.sellerResponseDeadline,
    ) &&
    (
      phase.value === 'PRIORITY' ||
      phase.value === 'COOLING' ||
      phase.value === 'FROZEN'
    )
  )
})

const canStartMatching = computed(() => {
  const data = reservation.value

  return (
    authStore.isAuthenticated &&
    isSeller.value &&
    data?.canStartMatching === true &&
    data.roundId !== null &&
    data.activeReservationCount > 0 &&
    isBeforeDeadline(
      data.sellerResponseDeadline,
    ) &&
    (
      phase.value === 'PRIORITY' ||
      phase.value === 'COOLING' ||
      phase.value === 'FROZEN'
    )
  )
})

const canRespond = computed(() => {
  const data = reservation.value

  return (
    authStore.isAuthenticated &&
    !isSeller.value &&
    data?.canRespond === true &&
    data.roundId !== null &&
    data.reservationId !== null &&
    hasInvitation.value &&
    !invitationExpired.value
  )
})

const refreshInterval = computed(() => {
  return phase.value === 'MATCHING'
    ? MATCHING_REFRESH_INTERVAL
    : NORMAL_REFRESH_INTERVAL
})

// ================================================
// 错误处理
// ================================================

function handleError(
  error: unknown,
  fallback: string,
) {
  if (axios.isAxiosError(error)) {
    if (error.response?.status === 401) {
      authStore.clearUser()

      errorMessage.value =
        '登录状态已失效，请重新登录'

      return
    }

    const message =
      error.response?.data?.message

    if (
      typeof message === 'string' &&
      message.length > 0
    ) {
      errorMessage.value = message
      return
    }
  }

  errorMessage.value = fallback
}

// ================================================
// 查询并同步预约状态
// ================================================

async function refreshReservation(
  preserveError = false,
) {
  if (
    !authStore.isAuthenticated ||
    loading.value ||
    submitting.value ||
    acceptedTrade.value !== null
  ) {
    return
  }

  const version = ++requestVersion

  loading.value = true

  if (!preserveError) {
    errorMessage.value = ''
  }

  try {
    const result = await getReservation(
      props.productId,
    )

    if (version !== requestVersion) {
      return
    }

    applyResponse(result)
  } catch (error) {
    if (version !== requestVersion) {
      return
    }

    reservation.value = null

    handleError(
      error,
      '预约信息加载失败，请稍后重试',
    )
  } finally {
    if (version === requestVersion) {
      loading.value = false
      lastRefreshAt = Date.now()
    }
  }
}

// ================================================
// 创建预约
// ================================================

async function handleReserve() {
  if (
    submitting.value ||
    loading.value ||
    !canReserve.value
  ) {
    return
  }

  const confirmed = window.confirm(
    '确认预约该商品？' +
    '候补排名可能随其他买家的加入而变化。',
  )

  if (!confirmed) {
    return
  }

  const version = ++requestVersion

  submitting.value = true
  successMessage.value = ''
  errorMessage.value = ''

  try {
    const result = await createReservation(
      props.productId,
    )

    if (version !== requestVersion) {
      return
    }

    applyResponse(result)

    successMessage.value =
      '预约成功，请关注候补排名及后续交易安排。'
  } catch (error) {
    if (version !== requestVersion) {
      return
    }

    reservation.value = null

    handleError(
      error,
      '预约失败，请刷新预约状态后重试',
    )
  } finally {
    if (version === requestVersion) {
      submitting.value = false
    }
  }
}

// ================================================
// 取消指定预约
// ================================================

async function handleCancel() {
  if (
    submitting.value ||
    loading.value ||
    !canCancel.value
  ) {
    return
  }

  const reservationId =
    reservation.value?.reservationId

  if (
    reservationId == null ||
    reservationId <= 0
  ) {
    errorMessage.value =
      '预约记录无效，请刷新页面后重试'

    return
  }

  const confirmed = window.confirm(
    '取消后不能重新加入本轮预约，' +
    '并且10分钟内不能再次预约该商品。' +
    '确认取消吗？',
  )

  if (!confirmed) {
    return
  }

  const version = ++requestVersion

  submitting.value = true
  successMessage.value = ''
  errorMessage.value = ''

  try {
    const result = await cancelReservation(
      props.productId,
      reservationId,
    )

    if (version !== requestVersion) {
      return
    }

    applyResponse(result)

    successMessage.value = '预约已取消。'
  } catch (error) {
    if (version !== requestVersion) {
      return
    }

    reservation.value = null

    handleError(
      error,
      '取消预约失败，请刷新状态后重试',
    )
  } finally {
    if (version === requestVersion) {
      submitting.value = false
    }
  }
}

// ================================================
// 卖家发起交易匹配
// ================================================

async function handleStartMatching() {
  if (
    submitting.value ||
    loading.value ||
    !canStartMatching.value
  ) {
    return
  }

  const roundId =
    reservation.value?.roundId

  if (roundId == null) {
    return
  }

  const confirmed = window.confirm(
    '确认开始交易匹配？' +
    '开始后将冻结候补队列，停止接受新预约，' +
    '并向第一候选买家发出交易邀请。',
  )

  if (!confirmed) {
    return
  }

  const version = ++requestVersion

  submitting.value = true
  successMessage.value = ''
  errorMessage.value = ''

  try {
    const result = await startMatching(
      props.productId,
      roundId,
    )

    if (version !== requestVersion) {
      return
    }

    syncServerTime(result.serverTime)

    successMessage.value =
      '交易匹配已开始，已向第一候选买家发出邀请。'
  } catch (error) {
    if (version !== requestVersion) {
      return
    }

    handleError(
      error,
      '发起交易匹配失败，请刷新后重试',
    )
  } finally {
    if (version === requestVersion) {
      submitting.value = false

      await refreshReservation(true)
    }
  }
}

// ================================================
// 买家接受或拒绝交易邀请
// ================================================

async function handleDecision(
  action: 'accept' | 'decline',
) {
  if (
    submitting.value ||
    loading.value ||
    !canRespond.value
  ) {
    return
  }

  const data = reservation.value

  if (
    !data ||
    data.roundId === null ||
    data.reservationId === null
  ) {
    return
  }

  const confirmed = window.confirm(
    action === 'accept'
      ? '确认接受交易邀请？接受后将建立正式交易。'
      : '确认拒绝交易邀请？拒绝后将退出本轮候补队列。',
  )

  if (!confirmed) {
    return
  }

  const version = ++requestVersion

  submitting.value = true
  successMessage.value = ''
  errorMessage.value = ''

  try {
    const result =
      action === 'accept'
        ? await acceptInvitation(
            props.productId,
            data.roundId,
            data.reservationId,
          )
        : await declineInvitation(
            props.productId,
            data.roundId,
            data.reservationId,
          )

    if (version !== requestVersion) {
      return
    }

    syncServerTime(result.serverTime)

    if (action === 'accept') {
      acceptedTrade.value = result

      successMessage.value =
        '你已接受交易邀请，正式交易建立成功。'

    } else if (
      result.roundStatus === 'CANCELLED'
    ) {
      successMessage.value =
        '已拒绝交易邀请，本轮交易匹配已结束。'

    } else {
      successMessage.value =
        '已拒绝交易邀请，你已退出本轮候补队列。'
    }
  } catch (error) {
    if (version !== requestVersion) {
      return
    }

    handleError(
      error,
      action === 'accept'
        ? '接受交易邀请失败，请刷新后重试'
        : '拒绝交易邀请失败，请刷新后重试',
    )
  } finally {
    if (version === requestVersion) {
      submitting.value = false

      // 成功接受后，商品已进入 TRADING。
      // 暂时保留正式交易响应，避免被普通预约查询覆盖。
      if (acceptedTrade.value === null) {
        await refreshReservation(true)
      }
    }
  }
}

// ================================================
// 登录身份、商品变化与组件生命周期
// ================================================

watch(
  [
    () => authStore.user?.id,
    () => props.productId,
    () => props.sellerId,
  ],
  () => {
    requestVersion++

    reservation.value = null
    acceptedTrade.value = null

    loading.value = false
    submitting.value = false

    errorMessage.value = ''
    successMessage.value = ''

    serverOffset = 0
    currentTime.value = Date.now()
    lastRefreshAt = 0

    if (authStore.isAuthenticated) {
      void refreshReservation()
    }
  },
  { immediate: true },
)

onMounted(async () => {
  timer = window.setInterval(() => {
    currentTime.value =
      Date.now() + serverOffset

    if (
      authStore.isAuthenticated &&
      !loading.value &&
      !submitting.value &&
      acceptedTrade.value === null &&
      Date.now() - lastRefreshAt
        >= refreshInterval.value
    ) {
      void refreshReservation()
    }
  }, 1000)

  // 商品详情属于公开页面，需要主动确认身份。
  if (!authStore.initialized) {
    try {
      await authStore.fetchCurrentUser()
    } catch {
      errorMessage.value =
        '登录状态查询失败，请重新加载页面'
    }
  }
})

onUnmounted(() => {
  requestVersion++

  if (timer !== undefined) {
    window.clearInterval(timer)
  }
})
</script>

<template>
  <section class="reservation-panel">
    <div class="panel-heading">
      <h2>商品预约与交易</h2>

      <button
        v-if="
          authStore.isAuthenticated &&
          !acceptedTrade
        "
        type="button"
        class="refresh-button"
        :disabled="loading || submitting"
        @click="refreshReservation()"
      >
        {{ loading ? '刷新中...' : '刷新状态' }}
      </button>
    </div>

    <p
      v-if="errorMessage"
      class="message error-message"
      role="alert"
    >
      {{ errorMessage }}
    </p>

    <div
      v-if="!authStore.initialized"
      class="notice"
    >
      正在确认登录状态...
    </div>

    <div
      v-else-if="!authStore.isAuthenticated"
      class="guest-panel"
    >
      <p>登录后即可查看预约状态并参与预约。</p>

      <RouterLink
        :to="{
          name: 'login',
          query: {
            redirect: route.fullPath,
          },
        }"
        class="primary-button"
      >
        登录后预约
      </RouterLink>
    </div>

    <!-- 正式交易建立成功 -->
    <template v-else-if="acceptedTrade">
      <div class="trade-success-panel">
        <h3>正式交易已建立</h3>

        <p>
          你已成功接受交易邀请，
          商品已进入交易履约阶段。
        </p>

        <div class="trade-info-row">
          <span>交易编号</span>

          <strong>
            #{{ acceptedTrade.tradeId }}
          </strong>
        </div>

        <div class="trade-info-row">
          <span>交易状态</span>
          <strong>履约中</strong>
        </div>

        <div class="trade-info-row">
          <span>履约截止时间</span>

          <strong>
            {{
              formatServerDate(
                acceptedTrade.fulfillmentDeadline,
              )
            }}
          </strong>
        </div>

        <p class="trade-timezone">
          以上时间均为北京时间。
        </p>
      </div>

      <div class="notice">
        正式交易已经创建。
        交易详情查询及履约操作将在后续阶段接入。
      </div>

      <RouterLink
        to="/products"
        class="primary-button"
      >
        返回商品列表
      </RouterLink>
    </template>

    <p
      v-else-if="loading && !reservation"
      class="notice"
    >
      正在加载预约信息...
    </p>

    <template v-else-if="reservation">
      <!-- 预约轮次及匹配状态 -->
      <div class="round-status">
        <span class="phase-label">
          {{ phaseLabel }}
        </span>

        <span class="buyer-count">
          当前 {{ reservation.activeReservationCount }}
          人{{ phase === 'MATCHING' ? '候选' : '预约' }}
        </span>
      </div>

      <!-- 普通预约或整体匹配倒计时 -->
      <div
        v-if="countdownLabel"
        class="countdown-panel"
      >
        <span>{{ countdownLabel }}</span>

        <strong>{{ countdown }}</strong>
      </div>

      <!-- 当前用户自己的预约状态 -->
      <div
        v-if="reservationStatusLabel"
        class="personal-status"
      >
        <span>我的预约</span>

        <strong>
          {{ reservationStatusLabel }}
        </strong>
      </div>

      <!-- 当前买家的候补排名 -->
      <div
        v-if="showQueuePosition"
        class="queue-panel"
        aria-live="polite"
      >
        <span class="queue-title">
          我的候补排名
        </span>

        <div class="queue-position">
          <strong>{{ queuePositionLabel }}</strong>

          <span
            v-if="
              !waitingForFirstDraw &&
              reservation.queuePosition !== null
            "
          >
            / {{ reservation.activeReservationCount }} 人
          </span>
        </div>

        <p
          v-if="
            reservation.queuePosition === 1 &&
            !waitingForFirstDraw
          "
          class="first-candidate"
        >
          {{ firstCandidateDescription }}
        </p>

        <p class="queue-description">
          {{ queueDescription }}
        </p>
      </div>

      <!-- 当前抽签版本 -->
      <div
        v-if="showDrawVersion"
        class="draw-version-panel"
      >
        <span>当前抽签版本</span>

        <strong>{{ drawVersionLabel }}</strong>
      </div>

      <!-- 买家的交易邀请 -->
      <div
        v-if="hasInvitation"
        class="invitation-panel"
        :class="{
          'invitation-expired': invitationExpired,
        }"
      >
        <h3>
          {{
            invitationExpired
              ? '交易邀请已到期'
              : '你收到了交易邀请'
          }}
        </h3>

        <p v-if="!invitationExpired">
          卖家已经开始交易匹配。
          请在规定时间内接受或拒绝邀请。
        </p>

        <p v-else>
          当前邀请响应期限已经结束，
          正在等待服务器更新匹配状态。
        </p>

        <div class="invitation-countdown">
          <span>邀请响应剩余</span>

          <strong>
            {{ invitationCountdown }}
          </strong>
        </div>

        <div class="invitation-time">
          <span>收到邀请时间</span>

          <span>
            {{
              formatServerDate(
                reservation.invitedAt,
              )
            }}
          </span>
        </div>

        <div class="invitation-actions">
          <button
            type="button"
            class="accept-button"
            :disabled="
              loading ||
              submitting ||
              !canRespond
            "
            @click="handleDecision('accept')"
          >
            {{
              submitting
                ? '处理中...'
                : '接受邀请'
            }}
          </button>

          <button
            type="button"
            class="cancel-button"
            :disabled="
              loading ||
              submitting ||
              !canRespond
            "
            @click="handleDecision('decline')"
          >
            拒绝邀请
          </button>
        </div>
      </div>

      <!-- 操作结果提示 -->
      <p
        v-if="successMessage"
        class="message success-message"
        role="status"
      >
        {{ successMessage }}
      </p>

      <!-- 卖家操作 -->
      <template v-if="isSeller">
        <button
          v-if="canStartMatching"
          type="button"
          class="primary-button"
          :disabled="loading || submitting"
          @click="handleStartMatching"
        >
          {{
            submitting
              ? '处理中...'
              : '发起交易匹配'
          }}
        </button>

        <div
          v-if="phase === 'MATCHING'"
          class="notice"
        >
          交易匹配正在进行。
          系统会依次邀请候选买家，
          买家拒绝或超时后自动递补，
          无需你手动操作。
        </div>

        <div v-else class="notice">
          这是你发布的商品。
          有有效预约且未超过卖家响应期限时，
          可以主动发起交易匹配。
        </div>
      </template>

      <!-- 买家操作 -->
      <template v-else>
        <button
          v-if="canReserve"
          type="button"
          class="primary-button"
          :disabled="loading || submitting"
          @click="handleReserve"
        >
          {{ submitting ? '提交中...' : '立即预约' }}
        </button>

        <button
          v-else-if="canCancel"
          type="button"
          class="cancel-button"
          :disabled="loading || submitting"
          @click="handleCancel"
        >
          {{ submitting ? '处理中...' : '取消预约' }}
        </button>

        <div
          v-else-if="
            phase === 'MATCHING' &&
            reservation.reservationStatus === 'ACTIVE'
          "
          class="notice"
        >
          当前正在等待前面的候选买家响应。
          若轮到你，页面将自动显示交易邀请。
        </div>

        <div
          v-else-if="!hasInvitation"
          class="notice"
        >
          当前暂不可发起预约或取消操作。
        </div>
      </template>
    </template>

    <div
      v-if="!acceptedTrade"
      class="rules"
    >
      <h3>预约与交易规则</h3>

      <ul>
        <li>
          首位买家预约后启动30分钟预约期。
        </li>

        <li>
          前1分钟为首位买家优先期，
          其他买家仍可参与预约。
        </li>

        <li>
          优先期结束后自动进行加权随机抽签，
          较早预约者拥有较高或相同的抽签权重。
        </li>

        <li>
          动态抽签期内，新买家加入将触发重新抽签，
          已有预约期限不会延长。
        </li>

        <li>
          买家取消预约后，其他候补者依次顺延，
          不重新进行随机抽签。
        </li>

        <li>
          预约期结束或卖家主动发起交易匹配后，
          停止接受新预约。
        </li>

        <li>
          每位买家最多同时参与5件商品预约。
        </li>

        <li>
          取消后不能重新加入同一轮预约，
          且10分钟内不能再次预约该商品。
        </li>

        <li>
          卖家应在首次预约后60分钟内发起交易匹配。
        </li>

        <li>
          整体交易匹配期为60分钟，
          每次买家邀请响应期最多15分钟。
        </li>

        <li>
          买家拒绝或超时后自动邀请下一位候选买家，
          不重新抽签，也不延长整体匹配期限。
        </li>

        <li>
          买家接受邀请后建立正式交易，
          初始履约期限为72小时。
        </li>
      </ul>
    </div>

    <p class="privacy-note">
      交易双方联系方式及履约管理功能将在后续阶段开放。
    </p>
  </section>
</template>

<style scoped>
.reservation-panel {
  display: flex;
  flex-direction: column;
  gap: 15px;
  padding: 20px;
  border: 1px solid #e0e8fb;
  border-radius: 12px;
  background: #f8faff;
}

.panel-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.panel-heading h2 {
  margin: 0;
  color: #202536;
  font-size: 18px;
}

.refresh-button {
  padding: 6px 0;
  border: 0;
  background: transparent;
  color: #4169e1;
  font-size: 12px;
  cursor: pointer;
}

.round-status {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.phase-label {
  padding: 6px 10px;
  border-radius: 6px;
  background: #eaf0ff;
  color: #4169e1;
  font-size: 12px;
  font-weight: 650;
}

.buyer-count {
  color: #64748b;
  font-size: 13px;
}

.countdown-panel {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 14px;
  border: 1px solid #e5eaf3;
  border-radius: 8px;
  background: white;
  color: #64748b;
  font-size: 13px;
}

.countdown-panel strong {
  color: #4169e1;
  font-size: 24px;
  font-variant-numeric: tabular-nums;
}

.personal-status {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px;
  border-radius: 8px;
  background: #ecfdf3;
  color: #16803c;
  font-size: 13px;
}

.queue-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px;
  border: 1px solid #dce5f8;
  border-radius: 10px;
  background: white;
}

.queue-title {
  color: #64748b;
  font-size: 13px;
}

.queue-position {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 8px;
}

.queue-position strong {
  color: #4169e1;
  font-size: 26px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}

.queue-position span {
  color: #94a3b8;
  font-size: 13px;
}

.first-candidate {
  margin: 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: #ecfdf3;
  color: #16803c;
  font-size: 12px;
  line-height: 1.7;
}

.queue-description {
  margin: 0;
  color: #64748b;
  font-size: 12px;
  line-height: 1.8;
}

.draw-version-panel {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #eef2f9;
  color: #64748b;
  font-size: 12px;
}

.draw-version-panel strong {
  color: #475569;
  font-weight: 650;
}

/* 交易邀请 */

.invitation-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border: 1px solid #b7e0c5;
  border-radius: 10px;
  background: #f0fdf4;
}

.invitation-panel h3 {
  margin: 0;
  color: #16803c;
  font-size: 16px;
}

.invitation-panel p {
  margin: 0;
  color: #52745e;
  font-size: 13px;
  line-height: 1.8;
}

.invitation-countdown {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px;
  border-radius: 8px;
  background: white;
  color: #64748b;
  font-size: 13px;
}

.invitation-countdown strong {
  color: #16803c;
  font-size: 26px;
  font-variant-numeric: tabular-nums;
}

.invitation-time {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  color: #64748b;
  font-size: 12px;
}

.invitation-actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.invitation-expired {
  border-color: #f0c6c6;
  background: #fef2f2;
}

.invitation-expired h3,
.invitation-expired p,
.invitation-expired .invitation-countdown strong {
  color: #b91c1c;
}

/* 正式交易建立成功 */

.trade-success-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px;
  border: 1px solid #b7e0c5;
  border-radius: 10px;
  background: #f0fdf4;
}

.trade-success-panel h3 {
  margin: 0;
  color: #16803c;
  font-size: 18px;
}

.trade-success-panel p {
  margin: 0;
  color: #52745e;
  font-size: 13px;
  line-height: 1.8;
}

.trade-info-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 6px;
  background: white;
  color: #64748b;
  font-size: 13px;
}

.trade-info-row strong {
  color: #166534;
}

.trade-success-panel .trade-timezone {
  font-size: 12px;
  color: #64748b;
}

/* 操作按钮 */

.primary-button,
.cancel-button,
.accept-button {
  display: block;
  box-sizing: border-box;
  width: 100%;
  padding: 12px 18px;
  border: 1px solid transparent;
  border-radius: 8px;
  font-size: 14px;
  font-weight: 650;
  text-align: center;
  text-decoration: none;
  cursor: pointer;
}

.primary-button {
  background: #4169e1;
  color: white;
}

.primary-button:hover {
  background: #3458c8;
}

.accept-button {
  background: #16803c;
  color: white;
}

.accept-button:hover {
  background: #166534;
}

.cancel-button {
  border-color: #f0c6c6;
  background: white;
  color: #c24141;
}

button:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.guest-panel p,
.notice,
.privacy-note {
  margin: 0;
  color: #64748b;
  font-size: 13px;
  line-height: 1.8;
}

.guest-panel .primary-button {
  margin-top: 12px;
}

.notice {
  padding: 10px 12px;
  border-radius: 8px;
  background: #eef2f9;
}

.rules {
  padding-top: 14px;
  border-top: 1px solid #e5eaf3;
}

.rules h3 {
  margin: 0 0 8px;
  color: #475569;
  font-size: 13px;
}

.rules ul {
  margin: 0;
  padding-left: 18px;
  color: #788196;
  font-size: 12px;
  line-height: 1.9;
}

.message {
  margin: 0;
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.7;
}

.error-message {
  background: #fef2f2;
  color: #b91c1c;
}

.success-message {
  background: #ecfdf3;
  color: #16803c;
}

.privacy-note {
  padding-top: 10px;
  border-top: 1px solid #e5eaf3;
  font-size: 12px;
}
</style>