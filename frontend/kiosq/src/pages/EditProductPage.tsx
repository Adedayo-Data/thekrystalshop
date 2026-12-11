import { useCallback, useEffect, useRef, useState } from "react";
import type { ChangeEvent, FormEvent } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api/client";
import { listSellerProducts, updateProduct } from "../api/products";
import Button from "../components/Button";
import EmptyState from "../components/EmptyState";
import ErrorState from "../components/ErrorState";
import Field from "../components/Field";
import Icon from "../components/Icon";
import LoadingState from "../components/LoadingState";
import ProductImage from "../components/ProductImage";
import Toast from "../components/Toast";
import { uploadsConfigured } from "../lib/cloudinary";
import { BETA_CAP_KOBO } from "../lib/config";
import { messageFor } from "../lib/errors";
import { formatNaira, parseNairaToKobo } from "../lib/money";
import { useImageUploads } from "../lib/useImageUploads";
import type { SellerProduct } from "../types/api";

type FieldErrors = { name?: string; price?: string; floorPrice?: string; photo?: string; form?: string };

export default function EditProductPage() {
  const { id = "" } = useParams();
  const [product, setProduct] = useState<SellerProduct | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<ApiError | null>(null);
  const [notFound, setNotFound] = useState(false);

  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [price, setPrice] = useState("");
  // Floor price is hidden for the beta (no haggling yet). It stays empty, so the server uses the asking price.
  const [floorPrice] = useState("");
  const [active, setActive] = useState(true);
  const [errors, setErrors] = useState<FieldErrors>({});
  const [saving, setSaving] = useState(false);
  const [saved, setSaved] = useState(false);
  // A replacement photo picked on this page. It uploads only when the seller saves.
  const uploads = useImageUploads();
  const photoInputRef = useRef<HTMLInputElement>(null);
  const [newPhotoId, setNewPhotoId] = useState<string | null>(null);
  const newPhoto = newPhotoId ? uploads.items.find((it) => it.id === newPhotoId) : undefined;
  const configured = uploadsConfigured();
  const busy = saving || uploads.busy;

  function onPickPhoto(e: ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    e.target.value = "";
    if (!file) return;
    let problem: string | null;
    if (newPhotoId) {
      problem = uploads.replace(newPhotoId, file);
    } else {
      const added = uploads.add([file], 1);
      problem = added.ids.length === 0 ? (added.problems[0] ?? "Could not use this photo.") : null;
      if (added.ids.length > 0) setNewPhotoId(added.ids[0]);
    }
    setErrors((prev) => ({ ...prev, photo: problem ?? undefined }));
  }

  function keepCurrentPhoto() {
    if (busy || !newPhotoId) return;
    uploads.remove(newPhotoId);
    setNewPhotoId(null);
    setErrors((prev) => ({ ...prev, photo: undefined }));
  }

  const fill = useCallback((p: SellerProduct) => {
    setProduct(p);
    setName(p.name);
    setDescription(p.description);
    setPrice(formatNaira(p.askingPriceKobo));
    setActive(p.active);
  }, []);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    setNotFound(false);
    try {
      const all = await listSellerProducts();
      const found = all.find((p) => p.id === id);
      if (found) fill(found);
      else setNotFound(true);
    } catch (e) {
      setLoadError(e instanceof ApiError ? e : new ApiError(0, "NETWORK_ERROR", "Network error"));
    } finally {
      setLoading(false);
    }
  }, [id, fill]);

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void load();
  }, [load]);

  useEffect(() => {
    if (!saved) return;
    const t = window.setTimeout(() => setSaved(false), 3000);
    return () => window.clearTimeout(t);
  }, [saved]);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (!product) return;
    const next: FieldErrors = {};
    const trimmedName = name.trim();
    if (!trimmedName) next.name = "Enter a name";

    const askingParsed = parseNairaToKobo(price);
    let askingKobo = 0;
    if (!askingParsed.ok) next.price = askingParsed.error;
    else if (askingParsed.kobo <= 0) next.price = "Enter a price above zero";
    else askingKobo = askingParsed.kobo;

    let floorKobo: number | undefined;
    if (floorPrice.trim() !== "") {
      const floorParsed = parseNairaToKobo(floorPrice);
      if (!floorParsed.ok) next.floorPrice = floorParsed.error;
      else if (askingKobo > 0 && floorParsed.kobo > askingKobo) {
        next.floorPrice = "This cannot be more than your asking price";
      } else floorKobo = floorParsed.kobo;
    }

    setErrors(next);
    if (Object.keys(next).length > 0) return;

    setSaving(true);
    setSaved(false);
    try {
      let imageUrl = product.imageUrl;
      if (newPhotoId) {
        await uploads.upload();
        const url = uploads.urlFor(newPhotoId);
        if (!url) {
          setErrors({ photo: "The new photo did not upload. Tap Save changes to try again." });
          return;
        }
        imageUrl = url;
      }
      const updated = await updateProduct(product.id, {
        name: trimmedName,
        description: description.trim(),
        imageUrl,
        askingPriceKobo: askingKobo,
        ...(floorKobo !== undefined ? { floorPriceKobo: floorKobo } : {}),
        active,
      });
      fill(updated);
      if (newPhotoId) {
        uploads.reset();
        setNewPhotoId(null);
      }
      setSaved(true);
    } catch (err) {
      const apiError = err instanceof ApiError ? err : new ApiError(0, "NETWORK_ERROR", "Network error");
      setErrors({ form: messageFor(apiError) });
    } finally {
      setSaving(false);
    }
  }

  if (loading) return <LoadingState message="Loading your product" />;
  if (loadError) return <ErrorState error={loadError} onRetry={() => void load()} />;
  if (notFound || !product) {
    return (
      <EmptyState
        title="Product not found"
        text="This product does not exist or is not yours."
        action={{ label: "Back to products", to: "/app/products" }}
      />
    );
  }

  return (
    <div className="flex flex-col gap-4 p-4">
      <Link to="/app/products" className="text-sm font-bold text-ink underline">
        Back to products
      </Link>
      <h1 className="text-2xl font-extrabold text-ink">Edit product</h1>
      <div className="flex flex-col gap-2">
        {newPhoto ? (
          <img
            src={newPhoto.previewUrl}
            alt={`New photo for ${product.name}`}
            className="w-40 rounded-lg border-2 border-ink object-cover"
          />
        ) : (
          <ProductImage url={product.imageUrl} alt={product.name} width={160} priority className="w-40" />
        )}
        {newPhoto ? (
          <p className="text-sm text-ink" aria-live="polite">
            {newPhoto.status === "uploading" ? `Uploading ${newPhoto.percent}%` : "New photo. It is saved when you tap Save changes."}
          </p>
        ) : null}
        <input
          ref={photoInputRef}
          type="file"
          accept="image/jpeg,image/png,image/webp"
          className="hidden"
          onChange={onPickPhoto}
          disabled={!configured || busy}
          aria-label="Choose a new photo"
        />
        <div className="flex flex-wrap gap-2">
          <Button
            variant="secondary"
            disabled={!configured || busy}
            onClick={() => photoInputRef.current?.click()}
          >
            <Icon name="camera" />
            Change photo
          </Button>
          {newPhoto ? (
            <Button variant="secondary" disabled={busy} onClick={keepCurrentPhoto}>
              Keep the current photo
            </Button>
          ) : null}
        </div>
        {errors.photo ? (
          <p role="alert" className="text-sm font-bold text-danger">
            {errors.photo}
          </p>
        ) : null}
      </div>

      <form onSubmit={(e) => void onSubmit(e)} noValidate className="flex flex-col gap-4">
        {errors.form ? (
          <p role="alert" className="rounded-card border-2 border-danger bg-danger-wash p-3 text-sm font-bold text-danger">
            {errors.form}
          </p>
        ) : null}
        <Field
          label="Name"
          value={name}
          maxLength={120}
          disabled={busy}
          error={errors.name}
          onChange={(e) => setName(e.target.value)}
        />
        <Field
          label="Asking price (₦)"
          inputMode="decimal"
          value={price}
          disabled={busy}
          error={errors.price}
          hint={`Most you can charge is ${formatNaira(BETA_CAP_KOBO)} during the beta.`}
          onChange={(e) => setPrice(e.target.value)}
        />
        {/* Floor price field: hidden for the beta, to be added back with price haggling.
        <Field
          label="Lowest price you would accept (optional)"
          inputMode="decimal"
          value={floorPrice}
          disabled={busy}
          error={errors.floorPrice}
          hint="Buyers never see this. Leave it empty and it is the same as your asking price."
          onChange={(e) => setFloorPrice(e.target.value)}
        />
        */}
        <Field
          multiline
          label="Description"
          value={description}
          maxLength={1000}
          disabled={busy}
          onChange={(e) => setDescription(e.target.value)}
        />
        <label className="flex min-h-12 items-center justify-between gap-3 rounded-card border-2 border-ink bg-card px-3">
          <span className="flex flex-col">
            <span className="text-base font-bold text-ink">{active ? "Active" : "Hidden"}</span>
            <span className="text-sm text-hint">
              {active ? "Buyers can open this product and pay." : "Buyers cannot see this product."}
            </span>
          </span>
          <input
            type="checkbox"
            role="switch"
            checked={active}
            disabled={busy}
            onChange={(e) => setActive(e.target.checked)}
            className="size-6 accent-black"
          />
        </label>
        <Button type="submit" loading={busy}>
          Save changes
        </Button>
      </form>
      {saved ? <Toast message="Changes saved" /> : null}
    </div>
  );
}
