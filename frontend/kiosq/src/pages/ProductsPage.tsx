import { useState } from "react";
import { Link } from "react-router";
import { listSellerProducts } from "../api/products";
import Button from "../components/Button";
import EmptyState from "../components/EmptyState";
import ErrorState from "../components/ErrorState";
import LoadingState from "../components/LoadingState";
import ShareSheet from "../components/ShareSheet";
import { deliveryUrl } from "../lib/cloudinary";
import { formatNaira } from "../lib/money";
import { useAsync } from "../lib/useAsync";
import type { SellerProduct } from "../types/api";

type FilterKey = "all" | "active" | "hidden";

const FILTERS: { key: FilterKey; label: string }[] = [
  { key: "all", label: "All" },
  { key: "active", label: "Active" },
  { key: "hidden", label: "Hidden" },
];

function matchesFilter(p: SellerProduct, filter: FilterKey): boolean {
  if (filter === "active") return p.active;
  if (filter === "hidden") return !p.active;
  return true;
}

export default function ProductsPage() {
  const { state, reload } = useAsync(listSellerProducts, []);
  const [search, setSearch] = useState("");
  const [filter, setFilter] = useState<FilterKey>("all");
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [shareOpen, setShareOpen] = useState(false);

  if (state.status === "loading") return <LoadingState message="Loading your products" />;
  if (state.status === "error") {
    return (
      <div className="p-4">
        <ErrorState error={state.error} onRetry={reload} />
      </div>
    );
  }

  const products = state.data;
  if (products.length === 0) {
    return (
      <div className="p-4">
        <EmptyState
          title="No products yet"
          text="Add your first product to get a link you can share."
          action={{ label: "Add a product", to: "/app/products/new" }}
        />
      </div>
    );
  }

  const term = search.trim().toLowerCase();
  const visible = products.filter(
    (p) => matchesFilter(p, filter) && (term === "" || p.name.toLowerCase().includes(term)),
  );
  const selectedCount = products.filter((p) => selected.has(p.id)).length;
  const allVisibleSelected = visible.length > 0 && visible.every((p) => selected.has(p.id));

  function toggle(id: string) {
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  function toggleAll() {
    setSelected((prev) => {
      const next = new Set(prev);
      if (allVisibleSelected) visible.forEach((p) => next.delete(p.id));
      else visible.forEach((p) => next.add(p.id));
      return next;
    });
  }

  return (
    <div className="flex flex-col gap-4 p-4">
      <div className="flex items-center justify-between gap-3">
        <h1 className="text-2xl font-extrabold text-ink">Your products</h1>
        <Link
          to="/app/products/new"
          className="inline-flex min-h-11 items-center rounded-full border-2 border-ink bg-ink px-4 text-sm font-bold text-white"
        >
          Add product
        </Link>
      </div>

      <input
        type="search"
        aria-label="Search products by name"
        placeholder="Search by name"
        value={search}
        maxLength={120}
        onChange={(e) => setSearch(e.target.value)}
        className="min-h-12 w-full rounded-full border-2 border-ink bg-card px-4 text-base text-ink"
      />

      <div role="group" aria-label="Filter products" className="flex gap-2">
        {FILTERS.map((f) => {
          const on = filter === f.key;
          return (
            <button
              key={f.key}
              type="button"
              aria-pressed={on}
              onClick={() => setFilter(f.key)}
              className={`min-h-11 rounded-full border-2 px-4 text-sm font-bold ${
                on
                  ? "border-ink bg-ink text-white"
                  : "border-ink bg-card text-ink"
              }`}
            >
              {f.label}
            </button>
          );
        })}
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <label className="flex min-h-11 items-center gap-2 text-base font-semibold text-ink">
          <input
            type="checkbox"
            checked={allVisibleSelected}
            disabled={visible.length === 0}
            onChange={toggleAll}
            className="size-5 accent-ink"
          />
          Select all
        </label>
        <p role="status" aria-live="polite" className="text-sm font-semibold text-ink-soft">
          {selectedCount} selected
        </p>
      </div>

      <Button
        variant="whatsapp"
        disabled={selectedCount === 0}
        onClick={() => setShareOpen(true)}
      >
        Share selected
      </Button>
      <ShareSheet
        products={products.filter((p) => selected.has(p.id))}
        open={shareOpen}
        onClose={() => setShareOpen(false)}
      />

      {visible.length === 0 ? (
        <EmptyState title="No matches" text="No products match your search or filter." />
      ) : (
        <ul className="flex flex-col gap-3">
          {visible.map((p) => (
            <li
              key={p.id}
              className="flex items-center gap-3 rounded-card border-2 border-ink bg-card p-3"
            >
              <input
                type="checkbox"
                aria-label={`Select ${p.name}`}
                checked={selected.has(p.id)}
                onChange={() => toggle(p.id)}
                className="size-5 shrink-0 accent-ink"
              />
              <Link
                to={`/app/products/${p.id}`}
                className="flex min-h-11 min-w-0 flex-1 items-center gap-3"
              >
                <img
                  src={deliveryUrl(p.imageUrl, 128)}
                  alt=""
                  width={64}
                  height={64}
                  loading="lazy"
                  decoding="async"
                  className="size-16 shrink-0 rounded-lg border-2 border-ink bg-rule object-cover"
                />
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-base font-bold text-ink">{p.name}</span>
                  <span className="block text-sm font-semibold text-ink-soft">
                    {formatNaira(p.askingPriceKobo)}
                  </span>
                  {p.active ? null : (
                    <span className="text-xs font-bold text-ink-soft">Hidden</span>
                  )}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
