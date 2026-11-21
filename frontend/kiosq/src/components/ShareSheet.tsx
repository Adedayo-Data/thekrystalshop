import { useEffect, useId, useState } from "react";
import { getProfile } from "../api/seller";
import type { SellerProduct } from "../types/api";
import {
  buildCaption,
  productLink,
  renderSticker,
  shareProduct,
} from "../lib/share";
import type { ShareOutcome } from "../lib/share";
import {
  COLLAGE_MAX,
  buildBulkCaption,
  pickFour,
  renderCollage,
  shareCollage,
} from "../lib/collage";
import Button from "./Button";
import Sheet from "./Sheet";

type ShareSheetProps = {
  products: SellerProduct[];
  open: boolean;
  onClose: () => void;
};

const OUTCOME_MESSAGES: Record<Exclude<ShareOutcome, "cancelled">, string> = {
  shared: "Shared. Pick WhatsApp to send it.",
  "fallback-opened":
    "The picture was saved to your phone. WhatsApp opened with your caption. Attach the picture there.",
  "caption-only":
    "We could not make the picture, so WhatsApp opened with the caption and link only.",
};

function SingleShare({ product }: { product: SellerProduct }) {
  const captionId = useId();
  const link = productLink(window.location.origin, product.id);
  const [caption, setCaption] = useState(() =>
    buildCaption(
      { name: product.name, askingPriceKobo: product.askingPriceKobo },
      link,
    ),
  );
  const [preview, setPreview] = useState<string | null>(null);
  const [previewFailed, setPreviewFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<ShareOutcome | null>(null);

  useEffect(() => {
    let url: string | null = null;
    let cancelled = false;
    renderSticker(product.imageUrl)
      .then((blob) => {
        if (cancelled) return;
        url = URL.createObjectURL(blob);
        setPreview(url);
      })
      .catch(() => {
        if (!cancelled) setPreviewFailed(true);
      });
    return () => {
      cancelled = true;
      if (url) URL.revokeObjectURL(url);
    };
  }, [product.imageUrl]);

  async function onShare() {
    setBusy(true);
    setOutcome(null);
    try {
      setOutcome(await shareProduct(product, caption));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="overflow-hidden rounded-card border-2 border-ink bg-paper">
        {preview ? (
          <img
            src={preview}
            alt={`${product.name} with the Transactions protected by Kiosq sticker`}
            className="block w-full"
          />
        ) : (
          <p className="p-4 text-sm text-ink-soft" role="status">
            {previewFailed
              ? "We could not make the picture. You can still share the caption and link."
              : "Making your picture..."}
          </p>
        )}
      </div>

      <div>
        <label htmlFor={captionId} className="mb-1 block text-sm font-bold text-ink">
          Caption
        </label>
        <textarea
          id={captionId}
          value={caption}
          onChange={(e) => setCaption(e.target.value)}
          rows={6}
          maxLength={1000}
          className="w-full rounded-card border-2 border-ink bg-card p-3 text-base text-ink"
        />
      </div>


      <Button variant="whatsapp" onClick={onShare} loading={busy}>
        Share to WhatsApp
      </Button>

      {outcome && outcome !== "cancelled" ? (
        <p
          role="status"
          className={`text-sm font-bold ${
            outcome === "caption-only" ? "text-ink" : "text-trust"
          }`}
        >
          {OUTCOME_MESSAGES[outcome]}
        </p>
      ) : null}
    </div>
  );
}

function BulkShare({ products }: { products: SellerProduct[] }) {
  const captionId = useId();
  const [sellerId, setSellerId] = useState<string | undefined>();
  useEffect(() => {
    let cancelled = false;
    getProfile()
      .then((profile) => {
        if (!cancelled) setSellerId(profile.id);
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, []);
  const needsTrim = products.length > COLLAGE_MAX;
  const [pickedIds, setPickedIds] = useState<string[]>(() =>
    needsTrim ? [] : products.map((p) => p.id),
  );
  const [editedCaption, setEditedCaption] = useState<string | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const [previewFailed, setPreviewFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<ShareOutcome | null>(null);

  const chosen = products.filter((p) => pickedIds.includes(p.id));
  const ready = chosen.length >= 2 && chosen.length <= COLLAGE_MAX;
  const caption =
    editedCaption ?? buildBulkCaption(chosen, window.location.origin, sellerId);
  const photoKey = chosen.map((p) => p.imageUrl).join("|");

  useEffect(() => {
    if (!ready) return;
    let url: string | null = null;
    let cancelled = false;
    renderCollage(photoKey.split("|"))
      .then((blob) => {
        if (cancelled) return;
        url = URL.createObjectURL(blob);
        setPreview(url);
        setPreviewFailed(false);
      })
      .catch(() => {
        if (!cancelled) {
          setPreview(null);
          setPreviewFailed(true);
        }
      });
    return () => {
      cancelled = true;
      if (url) URL.revokeObjectURL(url);
    };
  }, [photoKey, ready]);

  function toggle(id: string) {
    setPreview(null);
    setPreviewFailed(false);
    setEditedCaption(null);
    setPickedIds((prev) => {
      if (prev.includes(id)) return prev.filter((x) => x !== id);
      return prev.length >= COLLAGE_MAX ? prev : [...prev, id];
    });
  }

  function randomPick() {
    setPreview(null);
    setPreviewFailed(false);
    setEditedCaption(null);
    setPickedIds(pickFour(products).map((p) => p.id));
  }

  async function onShare() {
    setBusy(true);
    setOutcome(null);
    try {
      setOutcome(await shareCollage(chosen, caption));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3">
      {needsTrim ? (
        <div className="flex flex-col gap-2">
          <p className="text-sm font-bold text-ink">
            A collage holds up to 4 products. Pick 4 or fewer ({chosen.length} picked).
          </p>
          <Button variant="secondary" onClick={randomPick}>
            Pick 4 for me
          </Button>
          <ul className="flex max-h-48 flex-col gap-1 overflow-y-auto">
            {products.map((p) => {
              const on = pickedIds.includes(p.id);
              return (
                <li key={p.id}>
                  <label className="flex min-h-11 items-center gap-2 text-base text-ink">
                    <input
                      type="checkbox"
                      checked={on}
                      disabled={!on && pickedIds.length >= COLLAGE_MAX}
                      onChange={() => toggle(p.id)}
                      className="size-5 accent-ink"
                    />
                    <span className="min-w-0 truncate">{p.name}</span>
                  </label>
                </li>
              );
            })}
          </ul>
        </div>
      ) : null}
      {ready ? (
        <>
          <div className="overflow-hidden rounded-card border-2 border-ink bg-paper">
            {preview ? (
              <img
                src={preview}
                alt="Collage of your products with the Transactions protected by Kiosq sticker"
                className="block w-full"
              />
            ) : (
              <p className="p-4 text-sm text-ink-soft" role="status">
                {previewFailed
                  ? "We could not make the collage. You can still share the caption and links."
                  : "Making your collage..."}
              </p>
            )}
          </div>
          <div>
            <label htmlFor={captionId} className="mb-1 block text-sm font-bold text-ink">
              Caption
            </label>
            <textarea
              id={captionId}
              value={caption}
              onChange={(e) => setEditedCaption(e.target.value)}
              rows={8}
              maxLength={1000}
              className="w-full rounded-card border-2 border-ink bg-card p-3 text-base text-ink"
            />
          </div>
          <Button variant="whatsapp" onClick={onShare} loading={busy}>
            Share to WhatsApp
          </Button>
        </>
      ) : (
        <p className="text-sm text-ink-soft">Pick at least 2 products to make a collage.</p>
      )}
      {outcome && outcome !== "cancelled" ? (
        <p
          role="status"
          className={`text-sm font-bold ${
            outcome === "caption-only" ? "text-ink" : "text-trust"
          }`}
        >
          {OUTCOME_MESSAGES[outcome]}
        </p>
      ) : null}
    </div>
  );
}

/** Share sheet. One product uses the single flow, 2 or more use the collage flow. */
export default function ShareSheet({ products, open, onClose }: ShareSheetProps) {
  const first = products[0];
  return (
    <Sheet open={open} title="Share on WhatsApp" onClose={onClose}>
      {products.length > 1 ? (
        <BulkShare key={products.map((p) => p.id).join(",")} products={products} />
      ) : first ? (
        <SingleShare key={first.id} product={first} />
      ) : (
        <p className="text-sm text-ink-soft">Pick a product to share.</p>
      )}
    </Sheet>
  );
}
