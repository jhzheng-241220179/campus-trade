<script setup lang="ts">
import {
  onMounted,
  onUnmounted,
  ref,
  watch,
} from 'vue'

import { useRoute } from 'vue-router'
import axios from 'axios'

import { useAuthStore } from '../stores/auth'

import { getMyTrade } from '../api/trades'

import type {
  MyTradeDetailResponse,
} from '../api/trades'

import TradeDetailPanel
  from '../components/TradeDetailPanel.vue'

const route = useRoute()
const authStore = useAuthStore()

const detail = ref<MyTradeDetailResponse | null>(null)

const loading = ref(true)
const refreshing = ref(false)

const errorMessage = ref('')

let requestVersion = 0
let timer: number | undefined

const REFRESH_INTERVAL = 5000

function getTradeId(): number | null {
  const rawId = route.params.id

  if (
    typeof rawId !== 'string' ||
    !/^[1-9]\d*$/.test(rawId)
  ) {
    return null
  }

  const id = Number(rawId)

  return Number.isSafeInteger(id)
    ? id
    : null
}

function getErrorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status

    if (status === 401) {
      return '登录已失效，请重新登录'
    }

    if (status === 403 || status === 404) {
      return '交易不存在或当前用户无权访问'
    }
  }

  return '交易详情加载失败，请稍后重试'
}

async function loadTrade(
  background = false,
  force = false,
) {
  if (
    background &&
    !force &&
    (loading.value || refreshing.value)
  ) {
    return
  }

  const version = ++requestVersion

  const tradeId = getTradeId()
  const userId = authStore.user?.id

  if (!background) {
    loading.value = true
    refreshing.value = false

    detail.value = null
  } else {
    refreshing.value = true
  }

  errorMessage.value = ''

  try {
    if (tradeId === null) {
      errorMessage.value = '交易编号不合法'
      detail.value = null
      return
    }

    if (!userId) {
      errorMessage.value = '请先登录'
      detail.value = null
      return
    }

    const result = await getMyTrade(tradeId)

    if (
      version !== requestVersion ||
      authStore.user?.id !== userId ||
      getTradeId() !== tradeId
    ) {
      return
    }

    const trade = result.trade

    if (
      trade.tradeId !== tradeId ||
      (
        trade.sellerId !== userId &&
        trade.buyerId !== userId
      )
    ) {
      detail.value = null

      errorMessage.value =
        '当前用户无权访问该交易'

      return
    }

    detail.value = result
  } catch (error) {
    if (version !== requestVersion) {
      return
    }

    // 私有交易页面查询失败时停止展示旧数据。
    detail.value = null

    errorMessage.value = getErrorMessage(error)
  } finally {
    if (version === requestVersion) {
      loading.value = false
      refreshing.value = false
    }
  }
}

function refreshTrade() {
  void loadTrade(true, true)
}

watch(
  [
    () => route.params.id,
    () => authStore.user?.id,
  ],
  () => {
    void loadTrade()
  },
  { immediate: true },
)

onMounted(() => {
  timer = window.setInterval(() => {
    if (
      detail.value?.trade.status === 'IN_PROGRESS'
    ) {
      void loadTrade(true)
    }
  }, REFRESH_INTERVAL)
})

onUnmounted(() => {
  requestVersion++

  detail.value = null

  if (timer !== undefined) {
    window.clearInterval(timer)
  }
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

        <RouterLink to="/" class="back-link">
          返回首页
        </RouterLink>
      </header>

      <div class="page-heading">
        <h1>交易详情</h1>
        <p>查看交易记录及履约进度。</p>
      </div>

      <section v-if="loading" class="state-panel">
        <h2>正在加载交易</h2>
        <p>正在获取交易详情...</p>
      </section>

      <section
        v-else-if="errorMessage"
        class="state-panel"
      >
        <h2>无法加载交易</h2>

        <p role="alert">{{ errorMessage }}</p>

        <button
          type="button"
          @click="loadTrade()"
        >
          重新加载
        </button>

        <RouterLink to="/" class="back-link">
          返回首页
        </RouterLink>
      </section>

      <template v-else-if="detail && authStore.user">
        <section class="product-card">
          <div>
            <p class="caption">关联商品</p>

            <h2>{{ detail.productTitle }}</h2>
          </div>

          <RouterLink
            v-if="detail.trade.status === 'IN_PROGRESS'"
            :to="`/products/${detail.trade.productId}`"
            class="back-link"
          >
            查看商品详情
          </RouterLink>
        </section>

        <TradeDetailPanel
          :key="detail.trade.tradeId"
          :trade="detail.trade"
          :current-user-id="authStore.user.id"
          @refresh="refreshTrade"
        />
      </template>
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
  width: min(800px, 100%);
  margin: 0 auto;
  padding: 0 28px 64px;
  box-sizing: border-box;
}

.header {
  min-height: 84px;
  display: flex;
  justify-content: space-between;
  align-items: center;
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

.back-link {
  color: #4169e1;
  font-size: 14px;
  text-decoration: none;
}

.page-heading {
  padding: 32px 0 24px;
}

.page-heading h1 {
  margin: 0 0 10px;
  font-size: 30px;
}

.page-heading p {
  margin: 0;
  color: #64748b;
  font-size: 14px;
}

.product-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
  padding: 22px;
  margin-bottom: 20px;
  border: 1px solid #e5eaf3;
  border-radius: 14px;
  background: white;
}

.product-card h2 {
  margin: 8px 0 0;
  font-size: 20px;
  overflow-wrap: anywhere;
}

.caption {
  margin: 0;
  color: #64748b;
  font-size: 13px;
}

.state-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16px;
  padding: 36px;
  border: 1px solid #e5eaf3;
  border-radius: 16px;
  background: white;
  text-align: center;
}

.state-panel h2 {
  margin: 0;
  font-size: 20px;
}

.state-panel p {
  color: #64748b;
  font-size: 14px;
}

.state-panel button {
  padding: 11px 22px;
  border: 0;
  border-radius: 8px;
  background: #4169e1;
  color: white;
  cursor: pointer;
}

@media (max-width: 600px) {
  .container {
    padding: 0 16px 48px;
  }

  .page-heading h1 {
    font-size: 26px;
  }
}
</style>