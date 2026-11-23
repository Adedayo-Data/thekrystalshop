import LegalLayout, { Bullets, Section } from '../components/LegalLayout'
import { SUPPORT_EMAIL } from '../lib/config'
import { useSeo } from '../lib/useSeo'

export default function PrivacyPage() {
  useSeo({
    title: 'Privacy Policy | Kiosq',
    description: 'What personal information Kiosq collects, why we use it, who we share it with, and your choices.',
    path: '/privacy',
  })
  return (
    <LegalLayout title="Privacy Policy" updated="21 November 2026">
      <p>
        This policy explains what personal information Kiosq collects, why, who we share it with, and the choices
        you have. We aim to follow the Nigeria Data Protection Act. We collect only what we need to run orders,
        payments and disputes.
      </p>

      <Section title="1. What we collect">
        <p className="font-bold">Sellers</p>
        <Bullets
          items={[
            'Name, store name, email address and WhatsApp number.',
            'Bank name, account number and account name, when you add them to be paid.',
            'If you sign in with Google: your Google name and verified email address. We do not receive your Google password.',
            'Your products: photos, names, descriptions and prices.',
            'Your password, stored only as a one-way hash. We never see or store it in readable form.',
          ]}
        />
        <p className="font-bold">Buyers</p>
        <Bullets
          items={[
            'Name, phone number and delivery address.',
            'Order details, and any photos and notes you send when you report an issue.',
            'Your delivery PIN. It is stored encrypted and shown only to you.',
            'We do not ask buyers for an email address. For payment we create a private placeholder address for each order and send it to Flutterwave.',
          ]}
        />
        <p className="font-bold">Everyone</p>
        <Bullets
          items={[
            'Basic technical data such as IP address and device or browser type, used for security and to limit abuse.',
            'Anonymous visit counts for product links: a random ID kept in your browser, with the product and the day. It holds no name, phone number or IP address.',
            'A short source tag from the link a seller signed up through, if there was one, so we know which communities our sellers come from.',
            'Records of what happened to each order (for example paid, dispatched, delivered), for accuracy and disputes.',
          ]}
        />
      </Section>

      <Section title="2. Payment details">
        <p>
          Buyers pay on Flutterwave&apos;s page. Kiosq does not see or store card numbers or other payment
          credentials. We receive confirmation of the payment, its amount and a reference.
        </p>
      </Section>

      <Section title="3. Why we use it">
        <Bullets
          items={[
            'To create accounts, show product pages and process orders.',
            'To confirm payments, hold money in escrow and pay sellers.',
            'To let sellers deliver: once an order is paid, the seller sees the buyer\u2019s name, phone and address for that order.',
            'To look into disputes and decide on refunds or releases.',
            'To email sellers when a payment arrives and send account messages.',
            'To keep Kiosq secure, prevent fraud and meet legal duties.',
          ]}
        />
      </Section>

      <Section title="4. Who we share it with">
        <p>We do not sell your personal information. We share it only with:</p>
        <Bullets
          items={[
            'The other side of an order. Sellers see the buyer\u2019s name, phone and address for a paid order. Buyers see the store name and product details. Sellers never see the delivery PIN.',
            'Flutterwave, which processes payments.',
            'Cloudinary, which stores and delivers product and issue photos.',
            'Resend, which sends our emails.',
            'Google, only if you choose to sign in with Google.',
            'Hosting and database providers that run Kiosq (for example Render, Vercel and our database host).',
            'Authorities or other parties when the law requires it, or to protect people from fraud or harm.',
          ]}
        />
        <p>These providers handle data under their own terms and may process it outside Nigeria.</p>
      </Section>

      <Section title="5. How long we keep it">
        <p>
          We keep information for as long as needed to run the service, handle disputes, keep financial records and
          meet legal requirements. When it is no longer needed, we delete it or make it anonymous.
        </p>
      </Section>

      <Section title="6. How we protect it">
        <Bullets
          items={[
            'Connections use HTTPS.',
            'Passwords are hashed, and delivery PINs are encrypted.',
            'Access is limited by role: buyers, sellers and admins each see only what they need.',
            'We limit repeated login attempts and other abuse.',
          ]}
        />
        <p>No system is perfectly secure, so please keep your passwords, PINs and receipt links private.</p>
      </Section>

      <Section title="7. Browser storage">
        <p>
          Kiosq stores a login token in your browser so you stay signed in (sellers on the device, admins for the
          session), and a token for each order so buyers can open their order again. We do not use advertising
          cookies. We count page visits with Vercel Web Analytics, which sets no cookies. On our public pages (the
          home page, product and store pages, and the legal pages) we also use Google Analytics, but only if you
          accept it in the cookie banner. It sets cookies and sends the page address and basic device information to
          Google. It does not run on sign-up, login, order, seller or admin pages, and ad personalisation is switched
          off. You can change your choice at any time with the Cookie choices link at the bottom of this page. Google sign-in uses one short-lived security
          cookie while you sign in.
        </p>
      </Section>

      <Section title="8. Your choices and rights">
        <p>
          You can ask us to show you the information we hold about you, correct it, or delete it. You can also
          object to certain uses or ask us to limit them. We may need to keep some records, such as order and
          payment records, when the law or a dispute requires it. To make a request, write to{' '}
          <a className="font-bold underline" href={`mailto:${SUPPORT_EMAIL}`}>
            {SUPPORT_EMAIL}
          </a>
          . You may also complain to the Nigeria Data Protection Commission.
        </p>
      </Section>

      <Section title="9. Children">
        <p>Kiosq is not for anyone under 18, and we do not knowingly collect information from children.</p>
      </Section>

      <Section title="10. Changes">
        <p>
          We may update this policy. The date at the top shows the latest version. If a change is important, we will
          tell sellers by email.
        </p>
      </Section>
    </LegalLayout>
  )
}
