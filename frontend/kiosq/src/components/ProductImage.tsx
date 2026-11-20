import { deliveryUrl } from "../lib/cloudinary";

type ProductImageProps = {
  /** Cloudinary image URL from the API. */
  url: string;
  alt: string;
  /** Rendered width in CSS pixels, used for the base src and the aspect box. */
  width?: number;
  /** Set on the first image of a page so it loads right away. */
  priority?: boolean;
  className?: string;
};

export default function ProductImage({
  url,
  alt,
  width = 400,
  priority = false,
  className = "",
}: ProductImageProps) {
  const src = deliveryUrl(url, width);
  const srcSet = `${deliveryUrl(url, width)} 1x, ${deliveryUrl(url, width * 2)} 2x`;
  return (
    <div
      className={`aspect-square overflow-hidden rounded-card border-2 border-ink bg-rule ${className}`}
    >
      <img
        src={src}
        srcSet={srcSet}
        alt={alt}
        width={width}
        height={width}
        loading={priority ? "eager" : "lazy"}
        decoding="async"
        className="size-full object-cover"
      />
    </div>
  );
}
