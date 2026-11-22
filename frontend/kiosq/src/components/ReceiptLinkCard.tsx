import { useEffect, useRef, useState } from "react";
import { buildReceiptLink } from "../lib/orderToken";
import { tokenStore } from "../lib/tokenStore";
import Button from "./Button";
import Card from "./Card";
import Icon from "./Icon";

type ReceiptLinkCardProps = {
  orderId: string;
  /** Use stronger wording in PAID and DISPATCHED, where the link is the only backup. */
  strong?: boolean;
};

export default function ReceiptLinkCard({ orderId, strong = false }: ReceiptLinkCardProps) {
  const [notice, setNotice] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const resetTimer = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(resetTimer.current), []);

  const getLink = (): string | null => {
    const token = tokenStore.getOrder(orderId);
    return token ? buildReceiptLink(window.location.origin, orderId, token) : null;
  };

  const copy = async () => {
    const link = getLink();
    if (!link) {
      setNotice("We could not find your order access on this phone.");
      return;
    }
    try {
      await navigator.clipboard.writeText(link);
      setNotice("Link copied. Paste it somewhere only you can see.");
      setCopied(true);
      window.clearTimeout(resetTimer.current);
      resetTimer.current = window.setTimeout(() => setCopied(false), 2000);
    } catch {
      setNotice("Could not copy. Try Share to myself instead.");
    }
  };

  const share = async () => {
    const link = getLink();
    if (!link) {
      setNotice("We could not find your order access on this phone.");
      return;
    }
    try {
      if (typeof navigator.share === "function") {
        await navigator.share({ title: "My Kiosq receipt link", text: link });
      } else {
        window.open(`https://wa.me/?text=${encodeURIComponent(link)}`, "_blank", "noopener,noreferrer");
      }
    } catch {
      // The buyer closed the share dialog. Nothing to report.
    }
  };

  return (
    <Card className="flex flex-col gap-3">
      <div className="flex items-center gap-2">
        <Icon name="lock" />
        <h3 className="text-base font-bold">Save your receipt link</h3>
      </div>
      <p className="text-sm text-ink-soft">
        {strong
          ? "This link is your only way back to your delivery PIN if this phone clears its storage. Save it now."
          : "This link is your backup. If you lose access to this order, open it to get back in."}
      </p>
      <p className="flex items-start gap-2 rounded-input bg-warn-wash p-3 text-sm font-semibold text-warn">
        <Icon name="warning" />
        <span>
          Share it only with yourself, for example by using WhatsApp "message yourself". Anyone with
          this link can act as you on this order.
        </span>
      </p>
      <div className="flex flex-wrap gap-2">
        <Button variant="secondary" onClick={copy}>
          <Icon name={copied ? "check" : "copy"} />
          {copied ? "Copied!" : "Copy"}
        </Button>
        <Button variant="whatsapp" onClick={share}>
          Share to myself
        </Button>
      </div>
      {notice ? (
        <p role="status" className="text-sm font-semibold text-trust">
          {notice}
        </p>
      ) : null}
    </Card>
  );
}
