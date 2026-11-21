import { request } from './client'
import type { BatchProductsRequest, ProductInput, PublicProductView, SellerProduct, StorefrontView } from '../types/api'

export const getPublicProduct = (id: string) =>
  request<PublicProductView>(`/products/${encodeURIComponent(id)}`)

export const listSellerProducts = () => request<SellerProduct[]>('/seller/products', { auth: 'seller' })

export const createProduct = (body: ProductInput) =>
  request<SellerProduct>('/seller/products', { method: 'POST', body, auth: 'seller' })

export const createProductsBatch = (body: BatchProductsRequest) =>
  request<SellerProduct[]>('/seller/products/batch', { method: 'POST', body, auth: 'seller' })

export const updateProduct = (id: string, body: ProductInput) =>
  request<SellerProduct>(`/seller/products/${encodeURIComponent(id)}`, {
    method: 'PUT',
    body,
    auth: 'seller',
  })
export const getStorefront = (sellerId: string) =>
  request<StorefrontView>(`/stores/${encodeURIComponent(sellerId)}`)
