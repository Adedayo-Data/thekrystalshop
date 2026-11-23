import LegalLayout, { Bullets, Section } from '../components/LegalLayout'
import { SUPPORT_EMAIL } from '../lib/config'
import { useSeo } from '../lib/useSeo'

export default function TermsPage() {
  useSeo({
    title: 'Terms of Service | Kiosq',
    description: 'The terms for sellers and buyers who use Kiosq: how orders, escrow, fees, payouts and disputes work.',
    path: '/terms',
  })
  return (
    <LegalLayout title="Terms of Service" updated="21 November 2026">
      <p>
        These terms apply when you use Kiosq, either as a seller who shares product links or as a buyer who pays
        through one. By creating an account or paying for an order, you agree to them. Kiosq is in beta, so some
        things may change. If you do not agree, please do not use Kiosq.
      </p>

      <Section title="1. What Kiosq does">
        <p>
          Kiosq helps sellers who sell through chat apps and social media get paid with less risk. A buyer pays
          through Flutterwave checkout. Kiosq holds the money in escrow until the order is delivered and the
          buyer&apos;s inspection window has passed. Then the seller is paid out. Kiosq is not a bank and does not
          give you a bank account. Kiosq does not sell, ship or inspect items. The seller and the buyer make the
          deal between themselves.
        </p>
      </Section>

      <Section title="2. Who can use Kiosq">
        <Bullets
          items={[
            'You must be at least 18 years old and able to enter a contract.',
            'Kiosq is for sales in Nigeria. Prices and payments are in naira (₦).',
            'You must give true information and keep your login details safe. You are responsible for what happens under your account.',
          ]}
        />
      </Section>

      <Section title="3. How an order works">
        <Bullets
          items={[
            'The buyer opens the seller\u2019s product link, enters their name, phone number and delivery address, and pays through Flutterwave. Buyers do not need an account.',
            'The item price is always the seller\u2019s asking price on Kiosq, plus the Buyer Protection fee for the buyer. Item prices are capped at ₦50,000 during the beta.',
            'After payment, the buyer sees a secret 4-digit delivery PIN. The seller ships the item and marks it dispatched.',
            'When the item arrives, the buyer gives the PIN to the delivery person, and the seller enters it in Kiosq. The order is then marked delivered.',
            'The buyer then has 24 hours to inspect the item and report a problem. If there is no report, the money becomes ready for payout to the seller.',
            'The buyer can also confirm the delivery early to release the money sooner.',
          ]}
        />
        <p>
          Unpaid orders expire after 30 minutes. The buyer must keep their PIN private until the item is in their
          hands. Anyone who has the PIN can mark the order as delivered.
        </p>
      </Section>

      <Section title="4. Payouts to sellers">
        <p>
          Payouts are made by Kiosq by bank transfer to the account the seller has added to their profile. In the
          beta, payouts are made by hand, so they are not instant and Kiosq does not promise a payout time. A
          seller must add correct bank details. Kiosq is not responsible for a payout sent to details the seller
          entered wrongly. Kiosq may hold a payout while a dispute is open or while it checks for fraud or a
          legal requirement.
        </p>
      </Section>

      <Section title="5. Fees">
        <Bullets
          items={[
            'Sellers pay nothing to set up a store or share links. A seller receives 100% of the sale price they set.',
            'Buyers pay a Buyer Protection fee on top of the item price. It pays for holding the payment in escrow. The fee and the total are shown on the product page and at checkout before the buyer pays.',
            'Fees may change. A change applies to new orders only, and the amount is always shown before payment.',
            'Flutterwave may also charge its own payment fees under its own terms.',
          ]}
        />
      </Section>

      <Section title="6. Problems and disputes">
        <Bullets
          items={[
            'A buyer can report an issue only during the 24-hour window after delivery. The reasons are: not delivered or delayed, not as described, damaged, or something else. Photos are needed for every reason except not delivered.',
            'If a buyer reports an issue, the payout is paused. Kiosq looks at what both sides provide and decides to refund the buyer or release the money to the seller. Kiosq\u2019s decision is final within Kiosq. It does not take away your right to go to a court or other legal body.',
            'If a buyer sends an item back, the buyer pays the return transport, and the item must come back unbroken and in its original condition.',
            'If the PIN is entered wrongly five times, the order is locked and needs help from Kiosq.',
          ]}
        />
        <p>
          To raise a problem outside the app, write to{' '}
          <a className="font-bold underline" href={`mailto:${SUPPORT_EMAIL}`}>
            {SUPPORT_EMAIL}
          </a>{' '}
          and include your order number.
        </p>
      </Section>

      <Section title="7. What sellers must do">
        <Bullets
          items={[
            'Sell only items you own or have the right to sell. Describe them honestly and use your own photos or ones you may use.',
            'Do not sell anything illegal, stolen, counterfeit, dangerous or banned in Nigeria.',
            'Ship the item you listed, in good condition, and keep delivery honest. Do not ask buyers to pay outside Kiosq for an order started on Kiosq.',
            'Keep buyer details (name, phone, address) private. Use them only to deliver that order.',
          ]}
        />
      </Section>

      <Section title="8. What buyers must do">
        <Bullets
          items={[
            'Give a correct name, phone number and delivery address.',
            'Keep your PIN and receipt link private. Your receipt link lets anyone who has it act on your order.',
            'Inspect the item quickly and report a problem inside the 24-hour window. Do not report issues that are not true.',
          ]}
        />
      </Section>

      <Section title="9. Not allowed">
        <Bullets
          items={[
            'Fraud, money laundering, or using Kiosq to move money for something illegal.',
            'Trying to break, overload or get around Kiosq, including guessing PINs or tokens.',
            'Using someone else\u2019s account, identity or bank details.',
            'Uploading images or text that are illegal, hateful or that you have no right to share.',
          ]}
        />
        <p>
          Kiosq may suspend an account, cancel an order, or hold funds if it believes these rules are broken, or
          if the law requires it.
        </p>
      </Section>

      <Section title="10. Your content">
        <p>
          You keep ownership of the photos and text you upload. You give Kiosq permission to store, resize and show
          them so we can run the product pages, orders and share images, including adding the &quot;Transactions
          protected by Kiosq&quot; label on shared pictures.
        </p>
      </Section>

      <Section title="11. Our responsibility">
        <p>
          Kiosq does its best to keep the service running and your money safe, but the beta may have errors or
          downtime. Kiosq is not a party to the sale between buyer and seller and is not responsible for the quality,
          safety or legality of items. To the extent the law allows, Kiosq is not liable for indirect losses such as
          lost profit or lost sales, and its liability for any one order is limited to the amount paid for that
          order. Nothing in these terms removes rights that the law gives you and that cannot be removed.
        </p>
      </Section>

      <Section title="12. Ending your use">
        <p>
          You can stop using Kiosq at any time. Orders that are already paid still follow the steps above. Kiosq may
          end or change the service, and will try to give notice and finish open orders fairly.
        </p>
      </Section>

      <Section title="13. Changes and law">
        <p>
          We may update these terms. The date at the top shows the latest version. Using Kiosq after a change means
          you accept it. These terms are governed by the laws of the Federal Republic of Nigeria.
        </p>
      </Section>
    </LegalLayout>
  )
}
