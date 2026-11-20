import Icon from "./Icon";

type ToastProps = {
  message: string;
  variant?: "success" | "error";
};

export default function Toast({ message, variant = "success" }: ToastProps) {
  const success = variant === "success";
  return (
    <div
      role={success ? "status" : "alert"}
      className={`fixed inset-x-4 bottom-20 z-50 mx-auto flex min-h-12 max-w-sm items-center gap-2 rounded-full border-2 px-4 py-2 text-sm font-bold ${
        success
          ? "border-trust bg-trust-wash text-trust"
          : "border-danger bg-danger-wash text-danger"
      }`}
    >
      <Icon name={success ? "check" : "warning"} />
      <span>{message}</span>
    </div>
  );
}
