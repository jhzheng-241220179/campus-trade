import { api } from './http'
import type { ApiResponse } from './http'

export type ContactType = 'QQ' | 'WECHAT' | 'EMAIL'

export interface ContactResponse {
  contactType: ContactType | null
  contactValue: string | null
}

export interface ContactUpdateRequest {
  contactType: ContactType
  contactValue: string
}

export async function getContact(): Promise<ContactResponse> {
  const response = await api.get<ApiResponse<ContactResponse>>(
    '/auth/me/contact',
  )

  return response.data.data
}

export async function updateContact(
  data: ContactUpdateRequest,
): Promise<ContactResponse> {
  const response = await api.put<ApiResponse<ContactResponse>>(
    '/auth/me/contact',
    data,
  )

  return response.data.data
}

export async function clearContact(): Promise<ContactResponse> {
  const response = await api.delete<ApiResponse<ContactResponse>>(
    '/auth/me/contact',
  )

  return response.data.data
}