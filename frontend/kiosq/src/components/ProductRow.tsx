import { useRef } from "react";
import type { ChangeEvent } from "react";
import Field from "./Field";
import Icon from "./Icon";
import { formatNaira } from "../lib/money";
import { BETA_CAP_KOBO } from "../lib/config";
import type { PhotoStatus } from "../lib/useImageUploads";

/** Seller-only form values for one product. Prices are the text the seller typed. */
export type ProductRowValues = {
  name: string;
  price: string;
  floorPrice: string;
  description: string;
};

export type ProductRowErrors = {
  name?: string;
  price?: string;
  floorPrice?: string;
  photo?: string;
  /** Error from the server that names this row. */
  server?: string;
};

/** The row's photo as the upload hook sees it. Null when the seller removed it. */
export type ProductRowPhoto = {
  previewUrl: string;
  fileName: string;
  status: PhotoStatus;
  percent: number;
  error?: string;
};

type ProductRowProps = {
  index: number;
  photo: ProductRowPhoto | null;
  values: ProductRowValues;
  errors?: ProductRowErrors;
  disabled?: boolean;
  onChange: (values: ProductRowValues) => void;
  /** Adds a photo when there is none, or swaps the current one. The typed details stay. */
  onPickPhoto: (file: File) => void;
  /** Removes only the photo. The typed details stay. */
  onRemovePhoto: () => void;
  /** Removes the whole product from this batch. */
  onRemoveProduct: () => void;
};

const SMALL_BUTTON =
  "inline-flex min-h-11 items-center justify-center gap-1 rounded-full border-2 border-ink bg-card px-4 text-sm font-bold text-ink disabled:cursor-not-allowed disabled:opacity-50";

export default function ProductRow({
  index,
  photo,
  values,
  errors,
  disabled = false,
  onChange,
  onPickPhoto,
  onRemovePhoto,
  onRemoveProduct,
}: ProductRowProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const label = values.name.trim() || `Product ${index + 1}`;

  function set<K extends keyof ProductRowValues>(key: K, value: string) {
    onChange({ ...values, [key]: value });
  }

  function onFile(e: ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    e.target.value = "";
    if (file) onPickPhoto(file);
  }

  return (
    <li
      className={`flex flex-col gap-3 rounded-card border-2 bg-card p-3 ${
        errors?.server || errors?.photo ? "border-danger" : "border-ink"
      }`}
    >
      <div className="flex items-center justify-between gap-3">
        <p className="text-base font-bold text-ink">Product {index + 1}</p>
        <button
          type="button"
          onClick={onRemoveProduct}
          disabled={disabled}
          className={SMALL_BUTTON}
          aria-label={`Remove ${label} from this list`}
        >
          <Icon name="close" size={16} />
          Remove product
        </button>
      </div>

      <input
        ref={inputRef}
        type="file"
        accept="image/jpeg,image/png,image/webp"
        className="hidden"
        onChange={onFile}
        disabled={disabled}
        aria-label={photo ? `Choose a new photo for ${label}` : `Choose a photo for ${label}`}
      />

      {photo ? (
        <div className="flex items-start gap-3">
          <img
            src={photo.previewUrl}
            alt={`Photo for ${label}`}
            className="size-24 shrink-0 rounded-lg border-2 border-ink object-cover"
          />
          <div className="flex min-w-0 flex-col gap-2">
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                onClick={() => inputRef.current?.click()}
                disabled={disabled}
                className={SMALL_BUTTON}
              >
                <Icon name="camera" size={16} />
                Change photo
              </button>
              <button
                type="button"
                onClick={onRemovePhoto}
                disabled={disabled}
                className={SMALL_BUTTON}
              >
                Remove photo
              </button>
            </div>
            <PhotoStatusLine photo={photo} />
          </div>
        </div>
      ) : (
        <div className="flex flex-col gap-2 rounded-lg border-2 border-dashed border-ink p-3">
          <p className="text-sm text-ink">
            No photo yet. Your details below are kept.
          </p>
          <button
            type="button"
            onClick={() => inputRef.current?.click()}
            disabled={disabled}
            className={`${SMALL_BUTTON} self-start`}
          >
            <Icon name="camera" size={16} />
            Add a photo
          </button>
        </div>
      )}
      {errors?.photo ? (
        <p role="alert" className="text-sm font-bold text-danger">
          {errors.photo}
        </p>
      ) : null}

      {errors?.server ? (
        <p role="alert" className="text-sm font-bold text-danger">
          {errors.server}
        </p>
      ) : null}
      <Field
        label="Name"
        value={values.name}
        maxLength={120}
        disabled={disabled}
        error={errors?.name}
        onChange={(e) => set("name", e.target.value)}
      />
      <Field
        label="Asking price (₦)"
        inputMode="decimal"
        value={values.price}
        disabled={disabled}
        error={errors?.price}
        hint={`Most you can charge is ${formatNaira(BETA_CAP_KOBO)} during the beta.`}
        onChange={(e) => set("price", e.target.value)}
      />
      {/* Floor price field: hidden for the beta, to be added back with price haggling.
      <Field
        label="Lowest price you would accept (optional)"
        inputMode="decimal"
        value={values.floorPrice}
        disabled={disabled}
        error={errors?.floorPrice}
        hint="Buyers never see this. Leave it empty and it is the same as your asking price."
        onChange={(e) => set("floorPrice", e.target.value)}
      />
      */}
      <Field
        multiline
        label="Description"
        value={values.description}
        maxLength={1000}
        disabled={disabled}
        onChange={(e) => set("description", e.target.value)}
      />
    </li>
  );
}

function PhotoStatusLine({ photo }: { photo: ProductRowPhoto }) {
  return (
    <div className="min-h-5 text-sm" aria-live="polite">
      {photo.status === "preparing" ? <span>Getting ready…</span> : null}
      {photo.status === "uploading" ? (
        <div>
          <div
            className="h-2 w-full overflow-hidden rounded-full border border-ink"
            role="progressbar"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={photo.percent}
          >
            <div className="h-full bg-ink" style={{ width: `${photo.percent}%` }} />
          </div>
          <span>Uploading {photo.percent}%</span>
        </div>
      ) : null}
      {photo.status === "done" ? (
        <span className="inline-flex items-center gap-1 font-bold text-trust">
          <Icon name="check" size={16} />
          Uploaded
        </span>
      ) : null}
      {photo.status === "failed" ? (
        <span className="inline-flex items-start gap-1 font-bold text-danger">
          <Icon name="warning" size={16} />
          {photo.error ?? "Upload failed."}
        </span>
      ) : null}
    </div>
  );
}
