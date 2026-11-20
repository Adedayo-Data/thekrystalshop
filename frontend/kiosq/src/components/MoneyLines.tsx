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
    <dl className="text-base">
      <div className="flex justify-between py-1">
        <dt className="text-ink-soft">Item</dt>
        <dd className="font-semibold">{formatNaira(itemPriceKobo)}</dd>
      </div>
      <div className="flex justify-between py-1">
        <dt className="text-ink-soft">Kiosq fee</dt>
        <dd className="font-semibold">{formatNaira(buyerFeeKobo)}</dd>
      </div>
      <div className="mt-1 flex justify-between border-t-2 border-ink pt-2 text-lg font-bold">
        <dt>Total</dt>
        <dd>{formatNaira(totalKobo)}</dd>
      </div>
    </dl>
  );
}
