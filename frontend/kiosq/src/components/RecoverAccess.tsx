import { useState } from "react";
import type { FormEvent } from "react";
import { ApiError } from "../api/client";
import { recoverToken } from "../api/orders";
import { messageFor } from "../lib/errors";
import tokenStore from "../lib/tokenStore";
import type { OrderState } from "../types/api";
import Button from "./Button";
import Field from "./Field";

type RecoverAccessProps = {
  orderId: string;
  onRecovered: () => void;
  tokenRejected?: boolean;
  state?: OrderState;
};

export default function RecoverAccess({
  orderId,
  onRecovered,
  tokenRejected = false,
  state,
}: RecoverAccessProps) {
  const [phone, setPhone] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const unavailable = state === "PAID" || state === "DISPATCHED";

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const buyerPhone = phone.trim();
    if (!buyerPhone) {
      setError("Enter the phone number you used at checkout");
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const result = await recoverToken(orderId, { buyerPhone });
      tokenStore.setOrder(orderId, result.accessToken);
      onRecovered();
    } catch (err) {
      if (err instanceof ApiError) {
        // 403 always gets the same message, whatever the reason.
        setError(
          err.status === 429 || err.code === "RATE_LIMITED"
            ? "Too many tries, wait a minute"
            : messageFor(err, "recover-token"),
        );
      } else {
        setError("Something went wrong. Try again.");
      }
      setLoading(false);
    }
  }

  return (
    <section className="flex flex-col gap-4 rounded-card border-2 border-ink bg-card p-4">
      <h2 className="text-xl font-bold text-ink">Get back into your order</h2>

      {tokenRejected ? (
        <p role="alert" className="text-sm font-semibold text-ink">
          Your saved access for this order was not accepted. Someone else may have recovered
          this order, and your old link may have been replaced. You can recover it again
          below.
        </p>
      ) : null}

      {unavailable ? (
        <p className="text-base text-ink">
          While your order is being delivered, we cannot give access back by phone number.
          Open the receipt link you saved to get back in.
        </p>
      ) : (
        <form onSubmit={handleSubmit} className="flex flex-col gap-4" noValidate>
          <Field
            label="Phone number used at checkout"
            type="tel"
            inputMode="tel"
            autoComplete="tel"
            value={phone}
            onChange={(e) => setPhone(e.target.value)}
            maxLength={20}
            error={error ?? undefined}
          />
          <Button type="submit" loading={loading}>
            Get back in
          </Button>
        </form>
      )}
    </section>
  );
}
