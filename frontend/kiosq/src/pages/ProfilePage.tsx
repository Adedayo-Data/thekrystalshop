import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../api/client'
import { getDashboard, getProfile, updateProfile } from '../api/seller'
import Button from '../components/Button'
import Card from '../components/Card'
import ErrorState from '../components/ErrorState'
import Field from '../components/Field'
import Icon from '../components/Icon'
import LoadingState from '../components/LoadingState'
import Toast from '../components/Toast'
import { messageFor } from '../lib/errors'
import { useAsync } from '../lib/useAsync'
import type { SellerProfile, UpdateProfileRequest } from '../types/api'

type FieldName =
  | 'fullName'
  | 'storeName'
  | 'whatsappPhone'
  | 'bankName'
  | 'accountNumber'
  | 'accountName'

type FieldErrors = Partial<Record<FieldName, string>>

const FIELD_NAMES: FieldName[] = [
  'fullName',
  'storeName',
  'whatsappPhone',
  'bankName',
  'accountNumber',
  'accountName',
]

/** The API names the offending field inside its validation message. */
function fieldForMessage(message: string): FieldName | null {
  if (/store name/i.test(message)) return 'storeName'
  return FIELD_NAMES.find((name) => message.includes(name)) ?? null
}

function hasBank(profile: SellerProfile): boolean {
  return Boolean(profile.bankName || profile.accountNumber || profile.accountName)
}

function ProfileForm({
  profile,
  needsBankReminder,
  onSaved,
}: {
  profile: SellerProfile
  needsBankReminder: boolean
  onSaved: (profile: SellerProfile) => void
}) {
  const [fullName, setFullName] = useState(profile.fullName)
  const [storeName, setStoreName] = useState(profile.storeName)
  const [whatsappPhone, setWhatsappPhone] = useState(profile.whatsappPhone ?? '')
  const [bankName, setBankName] = useState(profile.bankName ?? '')
  const [accountNumber, setAccountNumber] = useState(profile.accountNumber ?? '')
  const [accountName, setAccountName] = useState(profile.accountName ?? '')
  const [errors, setErrors] = useState<FieldErrors>({})
  const [formError, setFormError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const [saved, setSaved] = useState(false)

  useEffect(() => {
    if (!saved) return
    const timer = window.setTimeout(() => setSaved(false), 4000)
    return () => window.clearTimeout(timer)
  }, [saved])

  const bankEmpty = !hasBank(profile)

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    if (saving) return
    setSaved(false)
    setFormError(null)

    const next: FieldErrors = {}
    const body: UpdateProfileRequest = {
      fullName: fullName.trim(),
      storeName: storeName.trim(),
      whatsappPhone: whatsappPhone.trim(),
    }
    if (!body.fullName) next.fullName = 'Enter your full name'
    if (!body.storeName) next.storeName = 'Enter your store name'
    if (!body.whatsappPhone) next.whatsappPhone = 'Enter your WhatsApp number'

    const bank = bankName.trim()
    const number = accountNumber.trim()
    const holder = accountName.trim()
    if (bank || number || holder) {
      if (!bank) next.bankName = 'Enter the bank name'
      if (!number) next.accountNumber = 'Enter the 10-digit account number'
      else if (!/^[0-9]{10}$/.test(number)) next.accountNumber = 'Account number must be 10 digits'
      if (!holder) next.accountName = 'Enter the account name'
      body.bankName = bank
      body.accountNumber = number
      body.accountName = holder
    }

    setErrors(next)
    if (Object.keys(next).length > 0) return

    setSaving(true)
    try {
      const updated = await updateProfile(body)
      onSaved(updated)
      setSaved(true)
    } catch (err) {
      if (err instanceof ApiError) {
        const message = messageFor(err)
        const field = err.code === 'VALIDATION_ERROR' || err.code === 'CONFLICT'
          ? fieldForMessage(err.message)
          : null
        if (field) setErrors({ [field]: message })
        else setFormError(message)
      } else {
        setFormError('Something went wrong on our side. Try again.')
      }
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={handleSubmit} noValidate className="flex flex-col gap-4">
      {!profile.whatsappPhone ? (
        <p
          role="status"
          className="rounded-card border-2 border-trust bg-trust-wash p-4 text-base font-semibold text-trust"
        >
          Welcome to Kiosq! Name your store and add your WhatsApp number. Your store link comes from
          your store name, so choose it before you share your first link.
        </p>
      ) : null}
      {needsBankReminder && bankEmpty ? (
        <div
          role="alert"
          className="flex items-start gap-2 rounded-card border-2 border-warn bg-warn-wash p-4 text-base font-semibold text-ink"
        >
          <Icon name="warning" />
          <p>Add your bank details so we can pay you. You have money waiting for payout.</p>
        </div>
      ) : null}

      <Card className="flex flex-col gap-4">
        <h2 className="text-lg font-bold">Your store</h2>
        <Field
          label="Full name"
          value={fullName}
          onChange={(e) => setFullName(e.target.value)}
          error={errors.fullName}
          autoComplete="name"
          maxLength={120}
        />
        <Field
          label="Store name"
          hint="Your store link comes from this name. If you change it, the old store link stops working."
          value={storeName}
          onChange={(e) => setStoreName(e.target.value)}
          error={errors.storeName}
          maxLength={120}
        />
        <Field
          label="WhatsApp number"
          type="tel"
          inputMode="tel"
          value={whatsappPhone}
          onChange={(e) => setWhatsappPhone(e.target.value)}
          error={errors.whatsappPhone}
          autoComplete="tel"
        />
      </Card>

      <Card className="flex flex-col gap-4">
        <div>
          <h2 className="text-lg font-bold">Payout bank details</h2>
          <p className="text-sm text-hint">
            Optional for now. Add them before your first payout is due. Fill in all three or leave all
            three empty.
          </p>
        </div>
        <Field
          label="Bank name"
          value={bankName}
          onChange={(e) => setBankName(e.target.value)}
          error={errors.bankName}
          maxLength={80}
        />
        <Field
          label="Account number"
          inputMode="numeric"
          value={accountNumber}
          onChange={(e) => setAccountNumber(e.target.value)}
          error={errors.accountNumber}
          maxLength={10}
          autoComplete="off"
        />
        <Field
          label="Account name"
          value={accountName}
          onChange={(e) => setAccountName(e.target.value)}
          error={errors.accountName}
          maxLength={120}
          autoComplete="off"
        />
      </Card>

      {formError ? (
        <p role="alert" className="text-sm font-semibold text-danger">
          {formError}
        </p>
      ) : null}

      <Button type="submit" loading={saving}>
        Save changes
      </Button>

      {saved ? <Toast message="Profile saved" /> : null}
    </form>
  )
}

export default function ProfilePage() {
  const profileState = useAsync(() => getProfile(), [])
  // The dashboard only drives the bank reminder. If it fails, the page still works.
  const dashboardState = useAsync(() => getDashboard(), [])
  const [override, setOverride] = useState<SellerProfile | null>(null)

  if (profileState.state.status === 'loading') return <LoadingState message="Loading your profile" />
  if (profileState.state.status === 'error') {
    return (
      <div className="p-4">
        <ErrorState error={profileState.state.error} onRetry={profileState.reload} />
      </div>
    )
  }

  const profile = override ?? profileState.state.data
  const needsBankReminder =
    dashboardState.state.status === 'ready' && dashboardState.state.data.availablePayoutKobo > 0

  return (
    <div className="flex flex-col gap-4 p-4">
      <h1 className="text-2xl font-bold">Profile</h1>
      <p className="text-sm text-hint">Signed in as {profile.email}</p>
      <ProfileForm profile={profile} needsBankReminder={needsBankReminder} onSaved={setOverride} />
    </div>
  )
}
