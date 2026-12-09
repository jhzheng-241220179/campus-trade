<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import axios from 'axios'

import { useAuthStore } from '../stores/auth'

import {
  getContact,
  updateContact,
  clearContact,
} from '../api/profile'

import type {
  ContactType,
  ContactResponse,
} from '../api/profile'

const authStore = useAuthStore()

const savedContact = ref<ContactResponse>({
  contactType: null,
  contactValue: null,
})

const contactType = ref<ContactType>('QQ')
const contactValue = ref('')

const loading = ref(true)
const saving = ref(false)
const loaded = ref(false)

const errorMessage = ref('')
const successMessage = ref('')

const contactLabels: Record<ContactType, string> = {
  QQ: 'QQ',
  WECHAT: '微信',
  EMAIL: '邮箱',
}

const hasContact = computed(() => {
  return (
    savedContact.value.contactType !== null &&
    savedContact.value.contactValue !== null
  )
})

const hasChanges = computed(() => {
  const value = contactValue.value.trim()

  if (!hasContact.value) {
    return value.length > 0
  }

  return (
    contactType.value !== savedContact.value.contactType ||
    value !== savedContact.value.contactValue
  )
})

const contactPlaceholder = computed(() => {
  switch (contactType.value) {
    case 'QQ':
      return '请输入 QQ 号码'
    case 'WECHAT':
      return '请输入微信联系账号'
    case 'EMAIL':
      return '请输入联系邮箱'
  }
})

const maxLength = computed(() => {
  switch (contactType.value) {
    case 'QQ':
      return 12
    case 'WECHAT':
      return 64
    case 'EMAIL':
      return 254
  }
})

function applyContact(contact: ContactResponse) {
  savedContact.value = contact

  contactType.value = contact.contactType ?? 'QQ'
  contactValue.value = contact.contactValue ?? ''
}

function resetMessages() {
  errorMessage.value = ''
  successMessage.value = ''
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
      return '当前操作未获授权，请刷新页面后重试'
    }

    if (status === 404) {
      return '账户不存在或当前不可用'
    }

    if (status === 400) {
      const message = error.response?.data?.message

      if (typeof message === 'string' && message) {
        return message
      }
    }
  }

  return fallback
}

async function loadContact() {
  if (saving.value) return

  loading.value = true
  loaded.value = false
  resetMessages()

  try {
    const result = await getContact()

    applyContact(result)
    loaded.value = true
  } catch (error) {
    applyContact({
      contactType: null,
      contactValue: null,
    })

    errorMessage.value = getErrorMessage(
      error,
      '联系方式加载失败，请稍后重试',
    )
  } finally {
    loading.value = false
  }
}

function validateContact(): string | null {
  const value = contactValue.value.trim()

  if (!value) {
    return '请输入联系账号'
  }

  if (value.length > maxLength.value) {
    return `联系账号不能超过 ${maxLength.value} 个字符`
  }

  if (/[\s\u0000-\u001f\u007f-\u009f]/u.test(value)) {
    return '联系账号不能包含空白或控制字符'
  }

  if (
    contactType.value === 'QQ' &&
    !/^[1-9][0-9]{4,11}$/.test(value)
  ) {
    return '请输入有效的 QQ 号码'
  }

  if (
    contactType.value === 'EMAIL' &&
    !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)
  ) {
    return '请输入有效的联系邮箱'
  }

  return null
}

async function saveContact() {
  if (
    !loaded.value ||
    loading.value ||
    saving.value ||
    !hasChanges.value
  ) {
    return
  }

  resetMessages()

  const validationError = validateContact()

  if (validationError) {
    errorMessage.value = validationError
    return
  }

  saving.value = true

  try {
    const result = await updateContact({
      contactType: contactType.value,
      contactValue: contactValue.value.trim(),
    })

    applyContact(result)

    successMessage.value = '联系方式已保存'
  } catch (error) {
    errorMessage.value = getErrorMessage(
      error,
      '联系方式保存失败，请稍后重试',
    )
  } finally {
    saving.value = false
  }
}

async function removeContact() {
  if (
    !loaded.value ||
    loading.value ||
    saving.value ||
    !hasContact.value
  ) {
    return
  }

  const confirmed = window.confirm(
    '确定清除联系方式吗？正在履约的交易对方将无法再查询该联系方式。',
  )

  if (!confirmed) return

  resetMessages()

  saving.value = true

  try {
    const result = await clearContact()

    applyContact(result)

    successMessage.value = '联系方式已清除'
  } catch (error) {
    errorMessage.value = getErrorMessage(
      error,
      '联系方式清除失败，请稍后重试',
    )
  } finally {
    saving.value = false
  }
}

function resetForm() {
  if (saving.value || loading.value) return

  applyContact(savedContact.value)
  resetMessages()
}

onMounted(loadContact)
</script>

<template>
  <div class="profile-page">
    <header class="profile-header">
      <div class="header-content">
        <RouterLink to="/" class="profile-brand">
          <span class="brand-icon">C</span>
          <span>CampusTrade</span>
        </RouterLink>

        <RouterLink to="/" class="back-link">
          返回首页
        </RouterLink>
      </div>
    </header>

    <main class="profile-container">
      <div class="page-heading">
        <h1>个人资料</h1>
        <p>查看账户信息，管理交易联系方式。</p>
      </div>

      <section class="profile-card">
        <h2>账户信息</h2>

        <dl class="account-info">
          <div class="info-row">
            <dt>昵称</dt>
            <dd>{{ authStore.user?.nickname }}</dd>
          </div>

          <div class="info-row">
            <dt>注册邮箱</dt>
            <dd>{{ authStore.user?.email }}</dd>
          </div>

          <div class="info-row">
            <dt>邮箱验证</dt>
            <dd>
              {{
                authStore.user?.emailVerified
                  ? '已验证'
                  : '未验证'
              }}
            </dd>
          </div>

          <div class="info-row">
            <dt>账户角色</dt>
            <dd>
              {{
                authStore.user?.role === 'ADMIN'
                  ? '管理员'
                  : '普通用户'
              }}
            </dd>
          </div>
        </dl>
      </section>

      <section class="profile-card">
        <h2>交易联系方式</h2>

        <p class="privacy-note">
          联系方式不会公开展示。
          只有正在进行正式交易的交易对方可以查看。
          交易结束后，对方将无法通过平台重新查询该联系方式。
        </p>

        <p v-if="loading" class="muted">
          正在加载联系方式...
        </p>

        <template v-else-if="loaded">
          <div class="current-contact">
            <span class="contact-caption">
              当前已保存的联系方式
            </span>

            <strong
              v-if="
                savedContact.contactType &&
                savedContact.contactValue
              "
            >
              {{ contactLabels[savedContact.contactType] }}：
              {{ savedContact.contactValue }}
            </strong>

            <span v-else class="muted">
              暂未设置联系方式
            </span>
          </div>

          <form
            class="contact-form"
            @submit.prevent="saveContact"
          >
            <div class="field">
              <label for="contact-type">
                联系方式类型
              </label>

              <select
                id="contact-type"
                v-model="contactType"
                :disabled="saving"
              >
                <option value="QQ">QQ</option>
                <option value="WECHAT">微信</option>
                <option value="EMAIL">邮箱</option>
              </select>
            </div>

            <div class="field">
              <label for="contact-value">
                联系账号
              </label>

              <input
                id="contact-value"
                v-model="contactValue"
                type="text"
                :maxlength="maxLength"
                :placeholder="contactPlaceholder"
                :inputmode="
                  contactType === 'QQ'
                    ? 'numeric'
                    : contactType === 'EMAIL'
                      ? 'email'
                      : 'text'
                "
                :disabled="saving"
                autocomplete="off"
                required
              />

              <small>
                请填写真实可用的联系方式。
                注册邮箱不会自动成为交易联系方式。
              </small>
            </div>

            <div class="form-actions">
              <button
                type="submit"
                class="primary-button"
                :disabled="saving || !hasChanges"
              >
                {{ saving ? '处理中...' : '保存联系方式' }}
              </button>

              <button
                type="button"
                class="secondary-button"
                :disabled="saving || !hasChanges"
                @click="resetForm"
              >
                撤销修改
              </button>

              <button
                v-if="hasContact"
                type="button"
                class="danger-button"
                :disabled="saving"
                @click="removeContact"
              >
                清除联系方式
              </button>
            </div>
          </form>
        </template>

        <button
          v-else
          type="button"
          class="secondary-button"
          @click="loadContact"
        >
          重新加载
        </button>

        <p
          v-if="errorMessage"
          class="error-message"
          role="alert"
        >
          {{ errorMessage }}
        </p>

        <p
          v-if="successMessage"
          class="success-message"
          role="status"
        >
          {{ successMessage }}
        </p>
      </section>
    </main>
  </div>
</template>

<style scoped>
.profile-page {
  min-height: 100vh;
  background: #f7f8fc;
  color: #202536;
}

.profile-header {
  background: #ffffff;
  border-bottom: 1px solid #e8edf5;
}

.header-content {
  width: min(1180px, 100%);
  min-height: 84px;
  margin: 0 auto;
  padding: 16px 28px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
}

.profile-brand {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  color: #202536;
  font-size: 21px;
  font-weight: 750;
  text-decoration: none;
}

.brand-icon {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  background: #4169e1;
  color: #ffffff;
}

.back-link {
  color: #4169e1;
  font-size: 14px;
  text-decoration: none;
}

.profile-container {
  width: min(760px, 100%);
  margin: 0 auto;
  padding: 40px 24px 64px;
}

.page-heading {
  margin-bottom: 28px;
}

.page-heading h1 {
  margin: 0 0 12px;
  font-size: 30px;
}

.page-heading p {
  margin: 0;
  color: #64748b;
  font-size: 14px;
}

.profile-card {
  display: flex;
  flex-direction: column;
  gap: 20px;
  padding: 28px;
  margin-bottom: 24px;
  border: 1px solid #e5eaf3;
  border-radius: 16px;
  background: #ffffff;
}

.profile-card h2 {
  margin: 0;
  font-size: 19px;
}

.account-info {
  margin: 0;
}

.info-row {
  display: grid;
  grid-template-columns: 100px minmax(0, 1fr);
  gap: 16px;
  padding: 14px 0;
  border-bottom: 1px solid #eef1f6;
  font-size: 14px;
}

.info-row:last-child {
  border-bottom: 0;
}

.info-row dt {
  color: #64748b;
}

.info-row dd {
  margin: 0;
  overflow-wrap: anywhere;
}

.privacy-note {
  margin: 0;
  color: #64748b;
  font-size: 14px;
  line-height: 1.8;
}

.current-contact {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 18px;
  border: 1px solid #e5eaf3;
  border-radius: 10px;
  background: #f8faff;
  overflow-wrap: anywhere;
}

.contact-caption {
  font-size: 13px;
  color: #64748b;
}

.contact-form {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.field label {
  color: #334155;
  font-size: 14px;
  font-weight: 650;
}

.field input,
.field select {
  width: 100%;
  padding: 13px 14px;
  border: 1px solid #dce3ee;
  border-radius: 9px;
  background: #ffffff;
  color: #202536;
  font: inherit;
  font-size: 14px;
}

.field input:focus,
.field select:focus {
  outline: 1px solid #4169e1;
  border-color: #4169e1;
}

.field small,
.muted {
  color: #64748b;
  font-size: 13px;
  line-height: 1.7;
}

.form-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

.primary-button,
.secondary-button,
.danger-button {
  padding: 11px 16px;
  border: 1px solid transparent;
  border-radius: 9px;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}

.primary-button {
  background: #4169e1;
  color: #ffffff;
}

.secondary-button {
  border-color: #dce3ee;
  background: #ffffff;
  color: #475569;
}

.danger-button {
  border-color: #fecaca;
  background: #ffffff;
  color: #dc2626;
}

button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.error-message {
  margin: 0;
  color: #dc2626;
  font-size: 14px;
  line-height: 1.7;
}

.success-message {
  margin: 0;
  color: #15803d;
  font-size: 14px;
  line-height: 1.7;
}

@media (max-width: 600px) {
  .profile-container {
    padding: 28px 16px 48px;
  }

  .profile-card {
    padding: 20px;
  }

  .header-content {
    padding: 16px 18px;
  }

  .form-actions {
    flex-direction: column;
  }

  .info-row {
    grid-template-columns: 80px minmax(0, 1fr);
  }
}
</style>