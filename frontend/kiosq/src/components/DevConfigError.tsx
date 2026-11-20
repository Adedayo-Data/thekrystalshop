type DevConfigErrorProps = {
  /** Names of the missing environment variables. */
  missing: string[];
};

export default function DevConfigError({ missing }: DevConfigErrorProps) {
  return (
    <div
      role="alert"
      className="rounded-card border-2 border-danger bg-danger-wash p-4 text-base text-ink"
    >
      <p className="font-bold">Setup problem</p>
      <p>
        This app is missing settings: {missing.join(", ")}. Add them to the
        .env file (see .env.example) and restart.
      </p>
    </div>
  );
}
