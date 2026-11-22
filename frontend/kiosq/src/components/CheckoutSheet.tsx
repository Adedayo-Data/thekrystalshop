import { useState } from "react";
import type { FormEvent } from "react";
import { ApiError } from "../api/client";
import { createOrder, getOrder, payOrder } from "../api/orders";
import { messageFor } from "../lib/errors";
import { formatNaira } from "../lib/money";
import { tokenStore } from "../lib/tokenStore";
import type { OrderView, PublicProductView } from "../types/api";
import Button from "./Button";
import Field from "./Field";
import MoneyLines from "./MoneyLines";
import ReceiptLinkCard from "./ReceiptLinkCard";
import Sheet from "./Sheet";

type CheckoutSheetProps = {
  product: PublicProductView;
  open: boolean;
  onClose: () => void;
};

type FieldErrors = Partial<Record<"name" | "phone" | "address", string>>;

const PHONE_RE = /^(\+234|234|0)\d{10}$/;

function toApiError(e: unknown): ApiError {
  return e instanceof ApiError ? e : new ApiError(0, "NETWORK_ERROR", "Network error");
}

export default function CheckoutSheet({ product, open, onClose }: CheckoutSheetProps) {
  const [name, setName] = useState("");
  const [phone, setPhone] = useState("");
  const [address, setAddress] = useState("");
  const [errors, setErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [orderId, setOrderId] = useState<string | null>(null);
  const [order, setOrder] = useState<OrderView | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [payError, setPayError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const loadOrder = async (id: string) => {
    setBusy(true);
    setLoadError(null);
    try {
      setOrder(await getOrder(id));
    } catch (e) {
      setLoadError(messageFor(toApiError(e)));
    } finally {
      setBusy(false);
    }
  };

  const onSubmit = async (event: FormEvent) => {
    event.preventDefault();
    const body = {
      productId: product.id,
      buyerName: name.trim(),
      buyerPhone: phone.trim().replace(/[\s-]/g, ""),
      deliveryAddress: address.trim(),
    };
    const next: FieldErrors = {};
    if (!body.buyerName) next.name = "Enter your name";
    if (!PHONE_RE.test(body.buyerPhone)) next.phone = "Enter a Nigerian phone number, like 08031234567";
    if (!body.deliveryAddress) next.address = "Enter where the item should be delivered";
    setErrors(next);
    setFormError(null);
    if (Object.keys(next).length > 0) return;

    setBusy(true);
    try {
      const created = await createOrder(body);
      // Save the token before any other request so a failure cannot lose it.
      tokenStore.setOrder(created.orderId, created.accessToken);
      setOrderId(created.orderId);
      await loadOrder(created.orderId);
    } catch (e) {
      setFormError(messageFor(toApiError(e)));
      setBusy(false);
    }
  };

  const onPay = async () => {
    if (!orderId) return;
    setBusy(true);
    setPayError(null);
    try {
      const { checkoutLink } = await payOrder(orderId);
      window.location.assign(checkoutLink);
    } catch (e) {
      setPayError(messageFor(toApiError(e)));
      setBusy(false);
    }
  };

  return (
    <Sheet open={open} title={orderId ? "Review your order" : "Buy this item"} onClose={onClose}>
      {!orderId ? (
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-3">
          <p className="text-base font-semibold">
            {product.name}: {formatNaira(product.priceKobo)}
          </p>
          <MoneyLines
            itemPriceKobo={product.priceKobo}
            buyerFeeKobo={product.buyerFeeKobo}
            totalKobo={product.totalKobo}
          />
          <Field label="Your name" value={name} error={errors.name} autoComplete="name" maxLength={100}
            onChange={(e) => setName(e.target.value)} />
          <Field label="Phone number" type="tel" inputMode="tel" value={phone} error={errors.phone}
            hint="Kiosq will never call, text, or WhatsApp you to ask for your 4-digit delivery PIN or bank details."
            autoComplete="tel" maxLength={16} onChange={(e) => setPhone(e.target.value)} />
          <Field label="Delivery address" multiline value={address} error={errors.address}
            autoComplete="street-address" maxLength={300} onChange={(e) => setAddress(e.target.value)} />
          {formError ? (
            <p role="alert" className="text-sm font-semibold text-danger">{formError}</p>
          ) : null}
          <Button type="submit" loading={busy}>Continue</Button>
        </form>
      ) : (
        <div className="flex flex-col gap-3">
          {loadError ? (
            <>
              <p role="alert" className="text-sm font-semibold text-danger">{loadError}</p>
              <Button loading={busy} onClick={() => loadOrder(orderId)}>Try again</Button>
            </>
          ) : order ? (
            <>
              <MoneyLines
                itemPriceKobo={order.itemPriceKobo}
                buyerFeeKobo={order.buyerFeeKobo}
                totalKobo={order.totalKobo}
              />
              <ReceiptLinkCard orderId={orderId} strong />
              {payError ? (
                <p role="alert" className="text-sm font-semibold text-danger">{payError}</p>
              ) : null}
              <Button loading={busy} onClick={onPay}>Continue to payment</Button>
            </>
          ) : (
            <p role="status" className="text-sm text-ink-soft">Loading your order...</p>
          )}
        </div>
      )}
    </Sheet>
  );
}
