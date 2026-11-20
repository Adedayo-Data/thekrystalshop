import { useRef, useState } from "react";
import type { ChangeEvent } from "react";
import Button from "./Button";
import DevConfigError from "./DevConfigError";
import Icon from "./Icon";
import { uploadsConfigured } from "../lib/cloudinary";
import type { ImageUploads } from "../lib/useImageUploads";

type PhotoPickerProps = {
  /** State from useImageUploads, owned by the parent so it can read urls. */
  uploads: ImageUploads;
  multiple?: boolean;
  maxCount?: number;
};

export default function PhotoPicker({
  uploads,
  multiple = false,
  maxCount = 20,
}: PhotoPickerProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [problems, setProblems] = useState<string[]>([]);
  const configured = uploadsConfigured();
  const limit = multiple ? maxCount : 1;
  const { items, busy, failedCount } = uploads;
  const full = items.length >= limit;

  function onChange(e: ChangeEvent<HTMLInputElement>) {
    const files = Array.from(e.target.files ?? []);
    e.target.value = "";
    if (files.length === 0) return;
    setProblems(uploads.addFiles(files, limit));
  }

  return (
    <div className="flex flex-col gap-3">
      {!configured ? (
        <DevConfigError
          missing={[
            "VITE_CLOUDINARY_CLOUD_NAME",
            "VITE_CLOUDINARY_UPLOAD_PRESET",
          ]}
        />
      ) : null}

      <input
        ref={inputRef}
        type="file"
        accept="image/jpeg,image/png,image/webp"
        multiple={multiple}
        className="hidden"
        onChange={onChange}
        disabled={!configured || busy || full}
        aria-label="Choose photos"
      />
      <Button
        variant="secondary"
        disabled={!configured || busy || full}
        onClick={() => inputRef.current?.click()}
      >
        <Icon name="camera" />
        {items.length === 0
          ? multiple
            ? "Add photos"
            : "Add a photo"
          : full
            ? `${items.length} of ${limit} added`
            : "Add more photos"}
      </Button>
      <p className="text-sm text-ink">
        JPG, PNG or WebP, up to 5 MB each.
        {multiple ? ` Up to ${limit} photos.` : ""}
      </p>

      {problems.length > 0 ? (
        <ul role="alert" className="text-sm font-bold text-danger">
          {problems.map((p) => (
            <li key={p}>{p}</li>
          ))}
        </ul>
      ) : null}

      {items.length > 0 ? (
        <ul className="grid grid-cols-2 gap-3">
          {items.map((it) => (
            <li
              key={it.id}
              className="relative flex flex-col gap-1 rounded-card border-2 border-ink bg-card p-2"
            >
              <img
                src={it.previewUrl}
                alt={`Preview of ${it.file.name}`}
                className="aspect-square w-full rounded-lg object-cover"
              />
              <button
                type="button"
                onClick={() => uploads.remove(it.id)}
                disabled={busy}
                aria-label={`Remove ${it.file.name}`}
                className="absolute right-3 top-3 flex size-11 items-center justify-center rounded-full border-2 border-ink bg-card disabled:opacity-50"
              >
                <Icon name="close" />
              </button>
              <div className="min-h-5 text-sm" aria-live="polite">
                {it.status === "preparing" ? <span>Getting ready…</span> : null}
                {it.status === "uploading" ? (
                  <div>
                    <div
                      className="h-2 w-full overflow-hidden rounded-full border border-ink"
                      role="progressbar"
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={it.percent}
                    >
                      <div
                        className="h-full bg-ink"
                        style={{ width: `${it.percent}%` }}
                      />
                    </div>
                    <span>Uploading {it.percent}%</span>
                  </div>
                ) : null}
                {it.status === "done" ? (
                  <span className="inline-flex items-center gap-1 font-bold text-trust">
                    <Icon name="check" size={16} />
                    Uploaded
                  </span>
                ) : null}
                {it.status === "failed" ? (
                  <span className="inline-flex items-start gap-1 font-bold text-danger">
                    <Icon name="warning" size={16} />
                    {it.error ?? "Upload failed."}
                  </span>
                ) : null}
              </div>
            </li>
          ))}
        </ul>
      ) : null}

      {failedCount > 0 ? (
        <Button
          variant="secondary"
          disabled={!configured || busy}
          onClick={() => void uploads.upload()}
        >
          Retry {failedCount} failed {failedCount === 1 ? "photo" : "photos"}
        </Button>
      ) : null}
    </div>
  );
}
