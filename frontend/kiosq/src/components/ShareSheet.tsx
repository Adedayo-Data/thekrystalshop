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
  partial:
    "Your phone could only share the first picture. The other pictures were saved to your phone. Add them in WhatsApp from your gallery.",
  "fallback-opened":
    "The picture was saved to your phone. WhatsApp opened with your caption. Attach the picture there.",
  "caption-only":
    "We could not make the picture, so WhatsApp opened with the caption and link only.",
};

function SingleShare({ product, storeSlug }: { product: SellerProduct; storeSlug?: string | null }) {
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
    renderSticker(product.imageUrl, storeSlug)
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
  }, [product.imageUrl, storeSlug]);

  async function onShare() {
    setBusy(true);
    setOutcome(null);
    try {
      setOutcome(await shareProduct(product, caption, storeSlug));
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
            alt={`${product.name} with the Protected by Kiosq badge`}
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

function BulkShare({ products, storeSlug }: { products: SellerProduct[]; storeSlug?: string | null }) {
  const captionId = useId();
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
    editedCaption ?? buildBulkCaption(chosen, window.location.origin, storeSlug);
  const photoKey = chosen.map((p) => p.imageUrl).join("|");

  useEffect(() => {
    if (!ready) return;
    let url: string | null = null;
    let cancelled = false;
    renderCollage(photoKey.split("|"), storeSlug)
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
  }, [photoKey, ready, storeSlug]);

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
      setOutcome(await shareCollage(chosen, caption, storeSlug));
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
                alt="Collage of your products with the Protected by Kiosq badge"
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

/**
 * Share sheet. One product uses the single flow, 2 or more share the collage first and then each product's own
 * picture. The store slug comes from the seller's profile so the badge can print the store link.
 */
export default function ShareSheet({ products, open, onClose }: ShareSheetProps) {
  const first = products[0];
  const [profile, setProfile] = useState<{ slug: string | null } | null>(null);
  useEffect(() => {
    if (!open || profile) return;
    let cancelled = false;
    getProfile()
      .then((p) => {
        if (!cancelled) setProfile({ slug: p.storeSlug ?? null });
      })
      .catch(() => {
        // Without the slug the badge shows the site name only and the caption lists product links.
        if (!cancelled) setProfile({ slug: null });
      });
    return () => {
      cancelled = true;
    };
  }, [open, profile]);
  return (
    <Sheet open={open} title="Share on WhatsApp" onClose={onClose}>
      {!profile ? (
        <p className="text-sm text-ink-soft" role="status">
          Getting your store ready...
        </p>
      ) : products.length > 1 ? (
        <BulkShare
          key={products.map((p) => p.id).join(",")}
          products={products}
          storeSlug={profile.slug}
        />
      ) : first ? (
        <SingleShare key={first.id} product={first} storeSlug={profile.slug} />
      ) : (
        <p className="text-sm text-ink-soft">Pick a product to share.</p>
      )}
    </Sheet>
  );
}
