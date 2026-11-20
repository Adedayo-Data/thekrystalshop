import { useId } from "react";
import type { InputHTMLAttributes, TextareaHTMLAttributes } from "react";

type CommonProps = {
  label: string;
  hint?: string;
  error?: string;
};

type InputFieldProps = CommonProps &
  Omit<InputHTMLAttributes<HTMLInputElement>, "id"> & { multiline?: false };

type TextareaFieldProps = CommonProps &
  Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, "id"> & {
    multiline: true;
  };

type FieldProps = InputFieldProps | TextareaFieldProps;

export default function Field(props: FieldProps) {
  const id = useId();
  const hintId = `${id}-hint`;
  const errorId = `${id}-error`;
  const { label, hint, error } = props;
  const describedBy =
    [hint ? hintId : null, error ? errorId : null].filter(Boolean).join(" ") ||
    undefined;
  const base = `w-full rounded-input border-2 bg-card px-3 text-base text-ink ${
    error ? "border-danger" : "border-ink"
  }`;

  let control;
  if (props.multiline) {
    // eslint-disable-next-line @typescript-eslint/no-unused-vars
    const { label: _l, hint: _h, error: _e, multiline: _m, className = "", ...rest } = props;
    control = (
      <textarea
        {...rest}
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
        className={`${base} min-h-24 py-3 ${className}`}
      />
    );
  } else {
    // eslint-disable-next-line @typescript-eslint/no-unused-vars
    const { label: _l, hint: _h, error: _e, multiline: _m, className = "", ...rest } = props;
    control = (
      <input
        {...rest}
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
        className={`${base} h-12 ${className}`}
      />
    );
  }

  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className="text-sm font-bold text-ink">
        {label}
      </label>
      {control}
      {hint ? (
        <p id={hintId} className="text-sm text-hint">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={errorId} role="alert" className="text-sm font-semibold text-danger">
          {error}
        </p>
      ) : null}
    </div>
  );
}
