import { useRef, useState } from "react";
import type { ChangeEvent } from "react";
import { useNavigate } from "react-router";
import { ApiError } from "../api/client";
import {
  createProduct,
  createProductsBatch,
  listSellerProducts,
} from "../api/products";
import Button from "../components/Button";
import ConfirmDialog from "../components/ConfirmDialog";
import DevConfigError from "../components/DevConfigError";
import ErrorState from "../components/ErrorState";
import Icon from "../components/Icon";
import LoadingState from "../components/LoadingState";
import ProductRow from "../components/ProductRow";
import type {
  ProductRowErrors,
  ProductRowPhoto,
  ProductRowValues,
} from "../components/ProductRow";
import ShareSheet from "../components/ShareSheet";
import { uploadsConfigured } from "../lib/cloudinary";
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

/**
 * One product being added. The photo is separate from the typed details, so removing or changing the
 * photo never clears the name, price or description.
 */
type Row = {
  id: string;
  photoId: string | null;
  values: ProductRowValues;
};

let rowCounter = 0;
function nextRowId(): string {
  rowCounter += 1;
  return `row-${Date.now()}-${rowCounter}`;
}

function hasTypedDetails(v: ProductRowValues): boolean {
  return [v.name, v.price, v.floorPrice, v.description].some((s) => s.trim() !== "");
}

/** Reads the item index from messages like "products[2].askingPriceKobo ...". */
function indexFromMessage(message: string): number | null {
  const match = /products\[(\d+)\]/.exec(message);
  return match ? Number(match[1]) : null;
}

export default function AddProductsPage() {
  const navigate = useNavigate();
  const uploads = useImageUploads();
  const { state, reload } = useAsync(() => listSellerProducts(), []);
  const inputRef = useRef<HTMLInputElement>(null);
  const [rows, setRows] = useState<Row[]>([]);
  const [rowErrors, setRowErrors] = useState<Record<string, ProductRowErrors>>(
    {},
  );
  const [pickProblems, setPickProblems] = useState<string[]>([]);
  const [formError, setFormError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState<SellerProduct[] | null>(null);
  const [confirmRemove, setConfirmRemove] = useState<Row | null>(null);
  const configured = uploadsConfigured();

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
  const room = Math.max(0, remaining - rows.length);
  const atLimit = remaining === 0;
  const busy = saving || uploads.busy;

  function photoFor(row: Row): ProductRowPhoto | null {
    if (!row.photoId) return null;
    const item = uploads.items.find((it) => it.id === row.photoId);
    if (!item) return null;
    return {
      previewUrl: item.previewUrl,
      fileName: item.file.name,
      status: item.status,
      percent: item.percent,
      error: item.error,
    };
  }

  function setRowError(rowId: string, error: ProductRowErrors | undefined) {
    setRowErrors((all) => {
      const next = { ...all };
      if (error) next[rowId] = error;
      else delete next[rowId];
      return next;
    });
  }

  /** "Add photos": one new product per accepted photo. */
  function onAddPhotos(e: ChangeEvent<HTMLInputElement>) {
    const files = Array.from(e.target.files ?? []);
    e.target.value = "";
    if (files.length === 0) return;
    if (room === 0) {
      setPickProblems([`You can add ${remaining} more ${remaining === 1 ? "product" : "products"} in total.`]);
      return;
    }
    const { problems, ids } = uploads.add(files, uploads.items.length + room);
    setPickProblems(problems);
    if (ids.length > 0) {
      setRows((r) => [
        ...r,
        ...ids.map((photoId) => ({ id: nextRowId(), photoId, values: EMPTY_ROW })),
      ]);
    }
  }

  /** Sets or clears only the photo message of a row, keeping its other messages. */
  function setPhotoError(rowId: string, photo: string | undefined) {
    const rest = { ...rowErrors[rowId] };
    delete rest.photo;
    delete rest.server;
    setRowError(rowId, photo ? { ...rest, photo } : Object.keys(rest).length > 0 ? rest : undefined);
  }

  /** Adds a photo to a row that has none, or swaps the photo of a row. The typed details stay. */
  function onPickPhoto(row: Row, file: File) {
    if (row.photoId) {
      setPhotoError(row.id, uploads.replace(row.photoId, file) ?? undefined);
      return;
    }
    const { problems, ids } = uploads.add([file], uploads.items.length + 1);
    if (ids.length === 0) {
      setPhotoError(row.id, problems[0] ?? "Could not use this photo.");
      return;
    }
    setRows((r) => r.map((x) => (x.id === row.id ? { ...x, photoId: ids[0] } : x)));
    setPhotoError(row.id, undefined);
  }

  function onRemovePhoto(row: Row) {
    if (busy || !row.photoId) return;
    uploads.remove(row.photoId);
    setRows((r) => r.map((x) => (x.id === row.id ? { ...x, photoId: null } : x)));
  }

  function removeProduct(row: Row) {
    if (busy) return;
    if (row.photoId) uploads.remove(row.photoId);
    setRows((r) => r.filter((x) => x.id !== row.id));
    setRowError(row.id, undefined);
    setConfirmRemove(null);
  }

  function onRemoveProduct(row: Row) {
    if (hasTypedDetails(row.values)) setConfirmRemove(row);
    else removeProduct(row);
  }

  function validate(): { inputs: ProductInput[] } | null {
    const errs: Record<string, ProductRowErrors> = {};
    const inputs: ProductInput[] = [];
    for (const row of rows) {
      const v = row.values;
      const e: ProductRowErrors = {};
      if (!row.photoId) e.photo = "Add a photo for this product";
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
      if (Object.keys(e).length > 0) errs[row.id] = e;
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
    if (busy || rows.length === 0) return;
    setFormError(null);
    const checked = validate();
    if (!checked) {
      setFormError("Fix the products marked in red, then try again.");
      return;
    }
    setSaving(true);
    try {
      const uploaded = await uploads.upload();
      const urls = rows.map((r) => (r.photoId ? uploads.urlFor(r.photoId) : undefined));
      if (!uploaded || urls.some((u) => u === undefined)) {
        setFormError("Some photos did not upload. Retry them, then save.");
        return;
      }
      const products = checked.inputs.map((p, i) => ({
        ...p,
        imageUrl: urls[i] as string,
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
        const target = index === null ? undefined : rows[index];
        if (target) {
          setRowErrors({ [target.id]: { server: message } });
          setFormError("Nothing was saved. Fix the product marked in red and save again.");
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

  const failed = uploads.failedCount;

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
          Edit a product to change it.
        </p>
      ) : (
        <div className="flex flex-col gap-3">
          {!configured ? (
            <DevConfigError
              missing={["VITE_CLOUDINARY_CLOUD_NAME", "VITE_CLOUDINARY_UPLOAD_PRESET"]}
            />
          ) : null}
          <p className="text-sm text-ink">
            {room === 0
              ? "You have added as many products as you can for now."
              : `You can add ${room} more ${room === 1 ? "product" : "products"}. Each photo starts a new product.`}
          </p>
          <input
            ref={inputRef}
            type="file"
            accept="image/jpeg,image/png,image/webp"
            multiple
            className="hidden"
            onChange={onAddPhotos}
            disabled={!configured || busy || room === 0}
            aria-label="Choose photos"
          />
          <Button
            variant="secondary"
            disabled={!configured || busy || room === 0}
            onClick={() => inputRef.current?.click()}
          >
            <Icon name="camera" />
            {rows.length === 0 ? "Add photos" : "Add more products"}
          </Button>
          <p className="text-sm text-ink">JPG, PNG or WebP, up to 5 MB each.</p>
          {pickProblems.length > 0 ? (
            <ul role="alert" className="text-sm font-bold text-danger">
              {pickProblems.map((p) => (
                <li key={p}>{p}</li>
              ))}
            </ul>
          ) : null}
        </div>
      )}

      {rows.length > 0 ? (
        <>
          <ul className="flex flex-col gap-4">
            {rows.map((row, i) => (
              <ProductRow
                key={row.id}
                index={i}
                photo={photoFor(row)}
                values={row.values}
                errors={rowErrors[row.id]}
                disabled={busy}
                onChange={(v) =>
                  setRows((r) => r.map((x) => (x.id === row.id ? { ...x, values: v } : x)))
                }
                onPickPhoto={(file) => onPickPhoto(row, file)}
                onRemovePhoto={() => onRemovePhoto(row)}
                onRemoveProduct={() => onRemoveProduct(row)}
              />
            ))}
          </ul>
          {failed > 0 ? (
            <Button
              variant="secondary"
              disabled={!configured || busy}
              onClick={() => void uploads.upload()}
            >
              Retry {failed} failed {failed === 1 ? "photo" : "photos"}
            </Button>
          ) : null}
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

      <ConfirmDialog
        open={confirmRemove !== null}
        title="Remove this product?"
        text="Its photo and the details you typed will be removed from this list. Nothing has been saved yet."
        confirmLabel="Remove product"
        cancelLabel="Keep it"
        onConfirm={() => (confirmRemove ? removeProduct(confirmRemove) : undefined)}
        onCancel={() => setConfirmRemove(null)}
      />

      <ShareSheet
        products={saved ?? []}
        open={saved !== null}
        onClose={() => navigate("/app/products")}
      />
    </div>
  );
}
