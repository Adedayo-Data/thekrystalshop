import { useCallback, useEffect, useState } from "react";
import type { FormEvent } from "react";
import { Link, useParams } from "react-router";
import { ApiError } from "../api/client";
import { listSellerProducts, updateProduct } from "../api/products";
import Button from "../components/Button";
import EmptyState from "../components/EmptyState";
import ErrorState from "../components/ErrorState";
import Field from "../components/Field";
import LoadingState from "../components/LoadingState";
import ProductImage from "../components/ProductImage";
import Toast from "../components/Toast";
import { BETA_CAP_KOBO } from "../lib/config";
import { messageFor } from "../lib/errors";
import { formatNaira, parseNairaToKobo } from "../lib/money";
import type { SellerProduct } from "../types/api";

type FieldErrors = { name?: string; price?: string; floorPrice?: string; form?: string };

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
      const updated = await updateProduct(product.id, {
        name: trimmedName,
        description: description.trim(),
        imageUrl: product.imageUrl,
        askingPriceKobo: askingKobo,
        ...(floorKobo !== undefined ? { floorPriceKobo: floorKobo } : {}),
        active,
      });
      fill(updated);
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
      <ProductImage url={product.imageUrl} alt={product.name} width={160} priority className="w-40" />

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
          disabled={saving}
          error={errors.name}
          onChange={(e) => setName(e.target.value)}
        />
        <Field
          label="Asking price (₦)"
          inputMode="decimal"
          value={price}
          disabled={saving}
          error={errors.price}
          hint={`Most you can charge is ${formatNaira(BETA_CAP_KOBO)} during the beta.`}
          onChange={(e) => setPrice(e.target.value)}
        />
        {/* Floor price field: hidden for the beta, to be added back with price haggling.
        <Field
          label="Lowest price you would accept (optional)"
          inputMode="decimal"
          value={floorPrice}
          disabled={saving}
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
          disabled={saving}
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
            disabled={saving}
            onChange={(e) => setActive(e.target.checked)}
            className="size-6 accent-black"
          />
        </label>
        <Button type="submit" loading={saving}>
          Save changes
        </Button>
      </form>
      {saved ? <Toast message="Changes saved" /> : null}
    </div>
  );
}
