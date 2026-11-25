import { Link } from "react-router";
import kiosqLogo from "../assets/logo/kiosq-logo.png";

// Source image is 491 x 263 px. Width is height * 491 / 263, rounded.
const SIZES = {
  lg: { height: 64, width: 119 },
  md: { height: 40, width: 75 },
} as const;

type LogoProps = {
  size?: keyof typeof SIZES;
  className?: string;
};

export default function Logo({ size = "md", className }: LogoProps) {
  const { width, height } = SIZES[size];
  // The logo always takes the visitor to the landing page.
  return (
    <Link to="/" aria-label="Kiosq home" className="inline-block shrink-0">
      <img
        src={kiosqLogo}
        alt="Kiosq"
        width={width}
        height={height}
        className={className}
      />
    </Link>
  );
}
