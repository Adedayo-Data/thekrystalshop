import { useState } from "react";
import { useNavigate } from "react-router";
import { ApiError } from "../api/client";
import {
  createProduct,
  createProductsBatch,
  listSellerProducts,
} from "../api/products";
import Button from "../components/Button";
import ComingSoon from "../components/ComingSoon";
import ErrorState from "../components/ErrorState";
import LoadingState from "../components/LoadingState";
import PhotoPicker from "../components/PhotoPicker";
import ProductRow from "../components/ProductRow";
import type {
  ProductRowErrors,
  ProductRowValues,
} from "../components/ProductRow";
import ShareSheet from "../components/ShareSheet";
import { BETA_CAP_KOBO } from "../lib/config";
import { messageFor } from "../lib/errors";
import { formatNaira, parseNairaToKobo } from "../lib/money";
import { useAsync } from "../lib/useAsync";
import { useImageUploads } from "../lib/useImageUploads";
import type { ProductInput, SellerProduct } from "../types/api";

const MAX_PRODUCTS = 20;
const EMPTY_ROW: ProductRowValues = {
  name: "",
  price: "",
  floorPrice: "",
  description: "",
};

/** Reads the item index from messages like "products[2].askingPriceKobo ...". */
function indexFromMessage(message: string): number | null {
  const match = /products\[(\d+)\]/.exec(message);
  return match ? Number(match[1]) : null;
}

export default function AddProductsPage() {
  const navigate = useNavigate();
  const uploads = useImageUploads();
  const { state, reload } = useAsync(() => listSellerProducts(), []);
  const [rows, setRows] = useState<Record<string, ProductRowValues>>({});
  const [rowErrors, setRowErrors] = useState<Record<string, ProductRowErrors>>(
    {},
  );
  const [formError, setFormError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState<SellerProduct[] | null>(null);

  if (state.status === "loading") return <LoadingState message="Loading" />;
  if (state.status === "error") {
    return (
      <div className="p-4">
        <ErrorState error={state.error} onRetry={reload} />
      </div>
    );
  }

  const used = state.data.length;
  const remaining = Math.max(0, MAX_PRODUCTS - used);
  const atLimit = remaining === 0;
  const busy = saving || uploads.busy;

  function valuesFor(id: string): ProductRowValues {
    return rows[id] ?? EMPTY_ROW;
  }

  function validate(): { inputs: ProductInput[] } | null {
    const errs: Record<string, ProductRowErrors> = {};
    const inputs: ProductInput[] = [];
    for (const item of uploads.items) {
      const v = valuesFor(item.id);
      const e: ProductRowErrors = {};
      const name = v.name.trim();
      if (name === "") e.name = "Enter a name";
      const price = parseNairaToKobo(v.price);
      if (!price.ok) e.price = price.error;
      else if (price.kobo <= 0) e.price = "Enter a price above ₦0";
      let floorKobo: number | undefined;
      if (v.floorPrice.trim() !== "") {
        const floor = parseNairaToKobo(v.floorPrice);
        if (!floor.ok) e.floorPrice = floor.error;
        else if (price.ok && floor.kobo > price.kobo) {
          e.floorPrice = "This cannot be more than your asking price";
        } else floorKobo = floor.kobo;
      }
      if (Object.keys(e).length > 0) errs[item.id] = e;
      else if (price.ok) {
        const input: ProductInput = {
          name,
          description: v.description.trim(),
          imageUrl: "",
          askingPriceKobo: price.kobo,
        };
        if (floorKobo !== undefined) input.floorPriceKobo = floorKobo;
        inputs.push(input);
      }
    }
    setRowErrors(errs);
    return Object.keys(errs).length > 0 ? null : { inputs };
  }

  async function submit(active: boolean, share: boolean) {
    if (busy || uploads.items.length === 0) return;
    setFormError(null);
    const checked = validate();
    if (!checked) {
      setFormError("Fix the rows marked in red, then try again.");
      return;
    }
    setSaving(true);
    try {
      const urls = await uploads.upload();
      if (!urls) {
        setFormError("Some photos did not upload. Retry them, then save.");
        return;
      }
      const products = checked.inputs.map((p, i) => ({
        ...p,
        imageUrl: urls[i],
        active,
      }));
      let created: SellerProduct[];
      try {
        created =
          products.length === 1
            ? [await createProduct(products[0])]
            : await createProductsBatch({ products });
      } catch (err) {
        if (!(err instanceof ApiError)) throw err;
        const message = messageFor(err);
        const index = indexFromMessage(err.message);
        const target = index === null ? undefined : uploads.items[index];
        if (target) {
          setRowErrors({ [target.id]: { server: message } });
          setFormError("Nothing was saved. Fix the row marked in red and save again.");
        } else {
          setFormError(message);
        }
        return;
      }
      if (share) setSaved(created);
      else navigate("/app/products");
    } catch {
      setFormError("Something went wrong on our side. Try again.");
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="flex flex-col gap-4 p-4">
      <h1 className="text-2xl font-bold text-ink">Add products</h1>
      <p className="text-base font-bold text-ink">
        {used} of {MAX_PRODUCTS} used
      </p>
      <p className="rounded-card border-2 border-ink bg-card p-3 text-sm text-ink">
        During the beta, a product can cost at most{" "}
        {formatNaira(BETA_CAP_KOBO)}.
      </p>

      {atLimit ? (
        <p
          role="status"
          className="rounded-card border-2 border-ink bg-card p-3 text-base font-bold text-ink"
        >
          You have {MAX_PRODUCTS} products, which is the most you can have.
          Hide or edit a product to make room.
        </p>
      ) : (
        <>
          <p className="text-sm text-ink">
            You can add {remaining} more {remaining === 1 ? "product" : "products"}.
          </p>
          <PhotoPicker uploads={uploads} multiple maxCount={remaining} />
        </>
      )}

      {uploads.items.length > 0 ? (
        <>
          <ul className="flex flex-col gap-4">
            {uploads.items.map((item, i) => (
              <ProductRow
                key={item.id}
                index={i}
                previewUrl={item.previewUrl}
                fileName={item.file.name}
                values={valuesFor(item.id)}
                errors={rowErrors[item.id]}
                disabled={busy}
                onChange={(v) => setRows((r) => ({ ...r, [item.id]: v }))}
              />
            ))}
          </ul>
          <ComingSoon>
            <Button variant="secondary" disabled>
              Let AI haggle down to my lowest price
            </Button>
          </ComingSoon>
          {formError ? (
            <p role="alert" className="text-sm font-bold text-danger">
              {formError}
            </p>
          ) : null}
          <div className="flex flex-col gap-3">
            <Button
              variant="whatsapp"
              loading={busy}
              onClick={() => void submit(true, true)}
            >
              Save and Share
            </Button>
            <Button
              variant="secondary"
              disabled={busy}
              onClick={() => void submit(false, false)}
            >
              Save as Draft
            </Button>
          </div>
        </>
      ) : null}

      <ShareSheet
        products={saved ?? []}
        open={saved !== null}
        onClose={() => navigate("/app/products")}
      />
    </div>
  );
}
