import { useEffect, useId, useState } from "react";
import { getProfile } from "../api/seller";
import type { SellerProduct } from "../types/api";
import {
  SPLIT_GROUP_SIZE,
  buildCaption,
  productLink,
  renderSticker,
  shareFilesWithCaption,
  shareProduct,
} from "../lib/share";
import type { ShareOutcome } from "../lib/share";
import { buildBulkCaption, pickFour } from "../lib/collage";
import { prepareBulkShare } from "../lib/bulkShare";
import type { Prepared } from "../lib/bulkShare";
import Button from "./Button";
import Sheet from "./Sheet";

type ShareSheetProps = {
  products: SellerProduct[];
  open: boolean;
  onClose: () => void;
};

const OUTCOME_MESSAGES: Record<Exclude<ShareOutcome, "cancelled">, string> = {
  shared: "Shared. Pick WhatsApp to send it.",
  "too-many":
    "Your phone cannot send this many pictures at once. Send them in groups below.",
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

function BulkShare({
  products,
  storeSlug,
  storeName,
}: {
  products: SellerProduct[];
  storeSlug?: string | null;
  storeName: string;
}) {
  const captionId = useId();
  // The collage uses up to 4 products picked at random. Every product still gets its own picture.
  const [collageIds, setCollageIds] = useState<string[]>(() =>
    pickFour(products).map((p) => p.id),
  );
  const [editedCaption, setEditedCaption] = useState<string | null>(null);
  const [progress, setProgress] = useState({ done: 0, total: 0 });
  const [prepared, setPrepared] = useState<Prepared | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<ShareOutcome | null>(null);
  const [groups, setGroups] = useState(false);
  const [sentParts, setSentParts] = useState<number[]>([]);

  const caption =
    editedCaption ?? buildBulkCaption(products, window.location.origin, storeSlug, storeName);
  const productKey = products.map((p) => p.id).join(",");
  const collageKey = collageIds.join(",");

  useEffect(() => {
    let cancelled = false;
    let url: string | null = null;
    // Starting a new preparation resets what the sheet shows. This is the intended response to a new selection.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setPrepared(null);
    setPreview(null);
    setOutcome(null);
    setGroups(false);
    setSentParts([]);
    const collageProducts = collageKey
      .split(",")
      .map((id) => products.find((p) => p.id === id))
      .filter((p): p is SellerProduct => Boolean(p));
    prepareBulkShare(
      products,
      collageProducts,
      storeName,
      storeSlug,
      (done, total) => {
        if (!cancelled) setProgress({ done, total });
      },
      () => cancelled,
    )
      .then((result) => {
        if (cancelled) return;
        if (result.collage) {
          url = URL.createObjectURL(result.collage);
          setPreview(url);
        }
        setPrepared(result);
      })
      .catch(() => {
        if (!cancelled) setPrepared({ items: [], skipped: products.length + 1, collage: null });
      });
    return () => {
      cancelled = true;
      if (url) URL.revokeObjectURL(url);
    };
    // products is read through productKey so a new array with the same products does not restart the work.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [productKey, collageKey, storeSlug, storeName]);

  async function onShare() {
    if (!prepared) return;
    setBusy(true);
    setOutcome(null);
    try {
      const result = await shareFilesWithCaption(prepared.items, caption);
      if (result === "too-many") setGroups(true);
      setOutcome(result);
    } finally {
      setBusy(false);
    }
  }

  async function onSharePart(index: number) {
    if (!prepared) return;
    const part = prepared.items.slice(index * SPLIT_GROUP_SIZE, (index + 1) * SPLIT_GROUP_SIZE);
    setBusy(true);
    try {
      const result = await shareFilesWithCaption(part, index === 0 ? caption : "");
      if (result !== "cancelled") setSentParts((prev) => [...prev, index]);
    } finally {
      setBusy(false);
    }
  }

  const preparing = !prepared;
  const percent = progress.total > 0 ? Math.round((progress.done / progress.total) * 100) : 0;
  const partCount = prepared ? Math.ceil(prepared.items.length / SPLIT_GROUP_SIZE) : 0;

  return (
    <div className="flex flex-col gap-3">
      <div className="overflow-hidden rounded-card border-2 border-ink bg-paper">
        {preview ? (
          <img
            src={preview}
            alt="Collage of your products with the Protected by Kiosq badge"
            className="block w-full"
          />
        ) : (
          <p className="p-4 text-sm text-ink-soft" role="status">
            {preparing ? "Making your collage..." : "We could not make the collage. You can still share the other pictures."}
          </p>
        )}
      </div>
      {products.length > 4 ? (
        <Button
          variant="secondary"
          disabled={preparing}
          onClick={() => setCollageIds(pickFour(products).map((p) => p.id))}
        >
          Pick different products for the collage
        </Button>
      ) : null}

      {preparing ? (
        <div role="status" className="flex flex-col gap-1">
          <p className="text-sm font-bold text-ink">
            Preparing pictures {Math.min(progress.done, progress.total)} of {progress.total}
          </p>
          <div className="h-3 overflow-hidden rounded-full border-2 border-ink bg-card">
            <div className="h-full bg-kiosq-green" style={{ width: `${percent}%` }} />
          </div>
          {products.length > 10 ? (
            <p className="text-sm text-ink-soft">
              A big share takes a while on slow data. Keep this open until it is ready.
            </p>
          ) : null}
        </div>
      ) : (
        <>
          {prepared.skipped > 0 ? (
            <p role="status" className="text-sm font-bold text-warn">
              {prepared.skipped === 1
                ? "1 picture could not be prepared and was left out."
                : `${prepared.skipped} pictures could not be prepared and were left out.`}
            </p>
          ) : null}
          <div>
            <label htmlFor={captionId} className="mb-1 block text-sm font-bold text-ink">
              Caption
            </label>
            <textarea
              id={captionId}
              value={caption}
              onChange={(e) => setEditedCaption(e.target.value)}
              rows={5}
              maxLength={1000}
              className="w-full rounded-card border-2 border-ink bg-card p-3 text-base text-ink"
            />
          </div>
          {groups ? (
            <div className="flex flex-col gap-2">
              {Array.from({ length: partCount }, (_, i) => (
                <Button
                  key={i}
                  variant={sentParts.includes(i) ? "secondary" : "whatsapp"}
                  loading={busy}
                  onClick={() => onSharePart(i)}
                >
                  {sentParts.includes(i) ? "Sent. Send again?" : `Send part ${i + 1} of ${partCount}`}
                </Button>
              ))}
            </div>
          ) : (
            <Button
              variant="whatsapp"
              onClick={onShare}
              loading={busy}
              disabled={prepared.items.length === 0}
            >
              Share to WhatsApp ({prepared.items.length} pictures)
            </Button>
          )}
        </>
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
  const [profile, setProfile] = useState<{ slug: string | null; storeName: string } | null>(null);
  useEffect(() => {
    if (!open || profile) return;
    let cancelled = false;
    getProfile()
      .then((p) => {
        if (!cancelled) setProfile({ slug: p.storeSlug ?? null, storeName: p.storeName });
      })
      .catch(() => {
        // Without the slug the badge shows the site name only and the caption lists product links.
        if (!cancelled) setProfile({ slug: null, storeName: "my store" });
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
          storeName={profile.storeName}
        />
      ) : first ? (
        <SingleShare key={first.id} product={first} storeSlug={profile.slug} />
      ) : (
        <p className="text-sm text-ink-soft">Pick a product to share.</p>
      )}
    </Sheet>
  );
}
