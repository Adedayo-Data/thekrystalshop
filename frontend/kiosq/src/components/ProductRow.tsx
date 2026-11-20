import Field from "./Field";
import ComingSoon from "./ComingSoon";
import Button from "./Button";
import { formatNaira } from "../lib/money";
import { BETA_CAP_KOBO } from "../lib/config";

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
  /** Error from the server that names this row. */
  server?: string;
};

type ProductRowProps = {
  index: number;
  previewUrl: string;
  fileName: string;
  values: ProductRowValues;
  errors?: ProductRowErrors;
  disabled?: boolean;
  onChange: (values: ProductRowValues) => void;
};

export default function ProductRow({
  index,
  previewUrl,
  fileName,
  values,
  errors,
  disabled = false,
  onChange,
}: ProductRowProps) {
  function set<K extends keyof ProductRowValues>(key: K, value: string) {
    onChange({ ...values, [key]: value });
  }
  return (
    <li
      className={`flex flex-col gap-3 rounded-card border-2 bg-card p-3 ${
        errors?.server ? "border-danger" : "border-ink"
      }`}
    >
      <div className="flex items-center gap-3">
        <img
          src={previewUrl}
          alt={`Preview of ${fileName}`}
          className="size-16 rounded-lg border-2 border-ink object-cover"
        />
        <p className="text-base font-bold text-ink">Product {index + 1}</p>
      </div>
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
      <ComingSoon>
        <Button variant="secondary" disabled>
          Fill the name from my photo
        </Button>
      </ComingSoon>
      <Field
        label="Asking price (₦)"
        inputMode="decimal"
        value={values.price}
        disabled={disabled}
        error={errors?.price}
        hint={`Most you can charge is ${formatNaira(BETA_CAP_KOBO)} during the beta.`}
        onChange={(e) => set("price", e.target.value)}
      />
      <Field
        label="Lowest price you would accept (optional)"
        inputMode="decimal"
        value={values.floorPrice}
        disabled={disabled}
        error={errors?.floorPrice}
        hint="Buyers never see this. Leave it empty and it is the same as your asking price."
        onChange={(e) => set("floorPrice", e.target.value)}
      />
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
