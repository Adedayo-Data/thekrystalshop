import { formatNaira } from "../lib/money";

type MoneyLinesProps = {
  itemPriceKobo: number;
  buyerFeeKobo: number;
  totalKobo: number;
};

export default function MoneyLines({
  itemPriceKobo,
  buyerFeeKobo,
  totalKobo,
}: MoneyLinesProps) {
  return (
    <div className="text-base">
      <dl>
        <div className="flex justify-between py-1">
          <dt className="text-ink-soft">Item</dt>
          <dd className="font-semibold">{formatNaira(itemPriceKobo)}</dd>
        </div>
        <div className="flex justify-between py-1">
          <dt className="text-ink-soft">Buyer Protection</dt>
          <dd className="font-semibold">{formatNaira(buyerFeeKobo)}</dd>
        </div>
        <div className="mt-1 flex justify-between border-t-2 border-ink pt-2 text-lg font-bold">
          <dt>Total</dt>
          <dd>{formatNaira(totalKobo)}</dd>
        </div>
      </dl>
      <p className="mt-2 text-sm text-ink-soft">
        Held in escrow until your delivery is confirmed with your 4-digit PIN and the 24-hour inspection
        window ends.
      </p>
    </div>
  );
}
