import { useState } from 'react'
import { Link } from 'react-router'
import { getCampaignAudience, listCampaigns, sendCampaign, sendCampaignTest } from '../api/admin'
import { ApiError } from '../api/client'
import Button from '../components/Button'
import ConfirmDialog from '../components/ConfirmDialog'
import EmptyState from '../components/EmptyState'
import ErrorState from '../components/ErrorState'
import Field from '../components/Field'
import LoadingState from '../components/LoadingState'
import { messageFor } from '../lib/errors'
import { usePolledAsync } from '../lib/usePolledAsync'

const MAX_SUBJECT = 150
const MAX_HTML = 100_000

function errText(err: unknown): string {
  return err instanceof ApiError ? messageFor(err) : 'Something went wrong. Try again.'
}

function formatWhen(iso: string): string {
  return new Date(iso).toLocaleString('en-NG', { dateStyle: 'medium', timeStyle: 'short' })
}

export default function AdminEmailPage() {
  const campaigns = usePolledAsync(() => listCampaigns(), 10_000)
  const [subject, setSubject] = useState('')
  const [html, setHtml] = useState('')
  const [errors, setErrors] = useState<{ subject?: string; html?: string }>({})
  const [busy, setBusy] = useState<'test' | 'send' | null>(null)
  const [sellerCount, setSellerCount] = useState<number | null>(null)
  const [message, setMessage] = useState<{ text: string; ok: boolean } | null>(null)

  const validate = (): boolean => {
    const next: { subject?: string; html?: string } = {}
    const s = subject.trim()
    const h = html.trim()
    if (!s) next.subject = 'Enter a subject'
    else if (s.length > MAX_SUBJECT) next.subject = `Keep the subject under ${MAX_SUBJECT} characters`
    if (!h) next.html = 'Paste the email HTML'
    else if (h.length > MAX_HTML) next.html = 'The HTML is too long'
    else if (/<script/i.test(h)) next.html = 'Remove the <script> tags. Email apps do not run scripts.'
    setErrors(next)
    return Object.keys(next).length === 0
  }

  const sendTest = async () => {
    if (busy || !validate()) return
    setBusy('test')
    setMessage(null)
    try {
      const res = await sendCampaignTest({ subject: subject.trim(), html: html.trim() })
      setMessage({ text: `Test email sent to ${res.sentTo}. Check your inbox and spam folder.`, ok: true })
    } catch (err) {
      setMessage({ text: errText(err), ok: false })
    } finally {
      setBusy(null)
    }
  }

  // Looks up how many sellers will get the email, then asks the admin to confirm.
  const askSend = async () => {
    if (busy || !validate()) return
    setMessage(null)
    try {
      const audience = await getCampaignAudience()
      setSellerCount(audience.sellerCount)
    } catch (err) {
      setMessage({ text: errText(err), ok: false })
    }
  }

  const confirmSend = async () => {
    if (busy) return
    setBusy('send')
    try {
      const created = await sendCampaign({ subject: subject.trim(), html: html.trim() })
      setMessage({ text: `Sending to ${created.recipientCount} sellers now. Follow progress below.`, ok: true })
      setSubject('')
      setHtml('')
      campaigns.reload()
    } catch (err) {
      setMessage({ text: errText(err), ok: false })
    } finally {
      setBusy(null)
      setSellerCount(null)
    }
  }

  return (
    <main className="mx-auto flex max-w-5xl flex-col gap-6 p-4">
      <header className="flex items-center justify-between gap-2">
        <h1 className="text-2xl font-bold">Email sellers</h1>
        <Link
          to="/admin"
          className="inline-flex min-h-12 items-center rounded-full border-2 border-ink bg-card px-6 font-bold"
        >
          Back to admin
        </Link>
      </header>

      {message ? (
        <p
          role={message.ok ? 'status' : 'alert'}
          className={`rounded-card border-2 p-3 text-sm font-bold ${
            message.ok ? 'border-trust bg-trust-wash text-trust' : 'border-danger bg-danger-wash text-danger'
          }`}
        >
          {message.text}
        </p>
      ) : null}

      <section className="flex flex-col gap-3" aria-labelledby="compose-h">
        <h2 id="compose-h" className="text-xl font-bold">
          Write an email
        </h2>
        <ul className="list-disc space-y-1 pl-5 text-sm text-ink-soft">
          <li>This goes to every seller. There is no unsubscribe link, so send important news only.</li>
          <li>
            Paste the body only and Kiosq adds its header and footer. Paste a full page (with an html tag) and it
            is sent exactly as written.
          </li>
          <li>Use inline styles and tables. Email apps ignore most other CSS. No scripts.</li>
          <li>
            Type {'{{name}}'} for the seller&apos;s first name and {'{{storeName}}'} for their store name. Both work in
            the subject and the body.
          </li>
          <li>Do not promise instant payouts or use numbers we cannot back up.</li>
          <li>Always send a test to yourself first. That is the preview.</li>
        </ul>
        <Field
          label="Subject"
          value={subject}
          maxLength={MAX_SUBJECT}
          error={errors.subject}
          onChange={(e) => {
            setSubject(e.target.value)
            setErrors((x) => ({ ...x, subject: undefined }))
          }}
        />
        <Field
          multiline
          label="Email HTML"
          value={html}
          maxLength={MAX_HTML}
          error={errors.html}
          spellCheck={false}
          className="min-h-80 font-mono text-sm"
          onChange={(e) => {
            setHtml(e.target.value)
            setErrors((x) => ({ ...x, html: undefined }))
          }}
        />
        <div className="flex flex-wrap gap-3">
          <Button variant="secondary" onClick={sendTest} loading={busy === 'test'} disabled={busy !== null}>
            Send test to me
          </Button>
          <Button onClick={askSend} disabled={busy !== null}>
            Send to all sellers
          </Button>
        </div>
      </section>

      <section className="flex flex-col gap-3" aria-labelledby="history-h">
        <h2 id="history-h" className="text-xl font-bold">
          Sent emails
        </h2>
        {campaigns.state.status === 'loading' ? <LoadingState message="Loading sent emails" /> : null}
        {campaigns.state.status === 'error' ? (
          <ErrorState error={campaigns.state.error} onRetry={campaigns.reload} />
        ) : null}
        {campaigns.state.status === 'ready' && campaigns.state.data.length === 0 ? (
          <EmptyState title="No emails sent yet" text="Emails you send to sellers show here." />
        ) : null}
        {campaigns.state.status === 'ready' && campaigns.state.data.length > 0 ? (
          <div className="overflow-x-auto rounded-card border-2 border-ink bg-card">
            <table className="w-full min-w-[640px] text-left text-sm">
              <thead>
                <tr className="border-b-2 border-ink bg-paper">
                  <th className="p-2">Subject</th>
                  <th className="p-2">Created</th>
                  <th className="p-2 text-center">Status</th>
                  <th className="p-2 text-center">Sellers</th>
                  <th className="p-2 text-center">Sent</th>
                  <th className="p-2 text-center">Waiting</th>
                  <th className="p-2 text-center">Failed</th>
                </tr>
              </thead>
              <tbody>
                {campaigns.state.data.map((c) => (
                  <tr key={c.id} className="border-b border-rule">
                    <td className="p-2 font-bold">{c.subject}</td>
                    <td className="p-2">{formatWhen(c.createdAt)}</td>
                    <td className="p-2 text-center">{c.status === 'COMPLETED' ? 'Done' : 'Sending'}</td>
                    <td className="p-2 text-center">{c.recipientCount}</td>
                    <td className="p-2 text-center font-bold">{c.sentCount}</td>
                    <td className="p-2 text-center">{c.pendingCount}</td>
                    <td className={`p-2 text-center ${c.failedCount > 0 ? 'font-bold text-danger' : ''}`}>
                      {c.failedCount}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}
      </section>

      <ConfirmDialog
        open={sellerCount !== null}
        title="Send to all sellers?"
        text={`This emails ${sellerCount ?? 0} seller${sellerCount === 1 ? '' : 's'} now and cannot be undone. Did you send yourself a test first?`}
        confirmLabel="Yes, send"
        loading={busy === 'send'}
        onConfirm={confirmSend}
        onCancel={() => {
          if (busy !== 'send') setSellerCount(null)
        }}
      />
    </main>
  )
}
