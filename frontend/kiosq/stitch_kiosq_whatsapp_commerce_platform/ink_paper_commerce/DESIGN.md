---
name: Ink & Paper Commerce
colors:
  surface: '#f9f9f9'
  surface-dim: '#dadada'
  surface-bright: '#f9f9f9'
  surface-container-lowest: '#ffffff'
  surface-container-low: '#f3f3f3'
  surface-container: '#eeeeee'
  surface-container-high: '#e8e8e8'
  surface-container-highest: '#e2e2e2'
  on-surface: '#1a1c1c'
  on-surface-variant: '#444748'
  inverse-surface: '#2f3131'
  inverse-on-surface: '#f0f1f1'
  outline: '#747878'
  outline-variant: '#c4c7c7'
  surface-tint: '#5f5e5e'
  primary: '#000000'
  on-primary: '#ffffff'
  primary-container: '#1c1b1b'
  on-primary-container: '#858383'
  inverse-primary: '#c9c6c5'
  secondary: '#006d30'
  on-secondary: '#ffffff'
  secondary-container: '#92f5a4'
  on-secondary-container: '#007233'
  tertiary: '#000000'
  on-tertiary: '#ffffff'
  tertiary-container: '#042014'
  on-tertiary-container: '#6d8a79'
  error: '#ba1a1a'
  on-error: '#ffffff'
  error-container: '#ffdad6'
  on-error-container: '#93000a'
  primary-fixed: '#e5e2e1'
  primary-fixed-dim: '#c9c6c5'
  on-primary-fixed: '#1c1b1b'
  on-primary-fixed-variant: '#474646'
  secondary-fixed: '#95f8a7'
  secondary-fixed-dim: '#79db8d'
  on-secondary-fixed: '#00210a'
  on-secondary-fixed-variant: '#005323'
  tertiary-fixed: '#caead6'
  tertiary-fixed-dim: '#afceba'
  on-tertiary-fixed: '#042014'
  on-tertiary-fixed-variant: '#314d3e'
  background: '#f9f9f9'
  on-background: '#1a1c1c'
  surface-variant: '#e2e2e2'
typography:
  display-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 32px
    fontWeight: '800'
    lineHeight: 38px
    letterSpacing: -0.03em
  headline-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 24px
    fontWeight: '800'
    lineHeight: 30px
    letterSpacing: -0.02em
  headline-md:
    fontFamily: Plus Jakarta Sans
    fontSize: 20px
    fontWeight: '700'
    lineHeight: 26px
    letterSpacing: -0.01em
  headline-sm:
    fontFamily: Plus Jakarta Sans
    fontSize: 18px
    fontWeight: '600'
    lineHeight: 24px
  body-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 16px
    fontWeight: '400'
    lineHeight: 24px
  body-md:
    fontFamily: Plus Jakarta Sans
    fontSize: 14px
    fontWeight: '400'
    lineHeight: 20px
  body-sm:
    fontFamily: Plus Jakarta Sans
    fontSize: 12px
    fontWeight: '400'
    lineHeight: 16px
  label-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 14px
    fontWeight: '700'
    lineHeight: 18px
    letterSpacing: 0.01em
  label-md:
    fontFamily: Plus Jakarta Sans
    fontSize: 12px
    fontWeight: '700'
    lineHeight: 16px
    letterSpacing: 0.02em
  label-sm:
    fontFamily: Plus Jakarta Sans
    fontSize: 11px
    fontWeight: '600'
    lineHeight: 14px
    letterSpacing: 0.03em
  currency-display:
    fontFamily: Plus Jakarta Sans
    fontSize: 28px
    fontWeight: '800'
    lineHeight: 32px
    letterSpacing: -0.02em
rounded:
  sm: 0.5rem
  DEFAULT: 1rem
  md: 1.5rem
  lg: 2rem
  xl: 3rem
  full: 9999px
spacing:
  gutter: 1rem
  margin: 1rem
  space-xs: 0.25rem
  space-sm: 0.5rem
  space-md: 1rem
  space-lg: 1.5rem
  space-xl: 2rem
---

## Brand & Style

This design system draws direct inspiration from editorial zines, hand-drawn ink illustrations, and tactile paper receipts, calibrated specifically for mobile chat-commerce in Nigeria. The personality is conversational, sharp, trustworthy, and unmistakably local—balancing informal merchant energy with uncompromising financial clarity. 

The aesthetic is built on high-contrast black ink over crisp paper surfaces, pairing 2px linework, subtle dot-grid paper patterns, and organic hand-drawn button motifs with robust, accessible digital layout standards. Critical emphasis is achieved through solid black highlight tags featuring inverse white text, emulating hand-stamped label maker tags. 

Zero drop shadows and zero color gradients are permitted. Visual priority is dictated strictly through stark line weight, structural framing, and deliberate typographic rhythm. The design feels as tangible and reliable as physical cash on a merchant’s counter.

## Colors

The palette operates under strict monochrome governance with a solitary, purposeful green trust accent.

- **Primary (`#0A0A0A` / `#000000`):** Pure pitch black ink. Used for all core text, 2px borders, icons, interactive outline strokes, and solid highlight blocks.
- **Secondary (`#15803D` & `#16A34A`):** Deep trust green. Strictly reserved for verified escrow and settlement states (e.g., "Funds Held in Escrow", "Payment Released to Merchant"). Never used for decorative elements or general buttons.
- **Tertiary (`#DCFCE7`):** Pale mint wash. Exclusively used as the container background for trust chips and escrow status receipts to contrast cleanly against white and ivory surfaces.
- **Neutral (`#FAFAFA` & `#FFFFFF`):** High-grade paper canvas. `#FFFFFF` serves as card bodies, chat bubbles, and modal sheets; `#FAFAFA` acts as the tactile viewport substrate. Dot grids are drawn using `#E5E5E5` on 12px matrix centers.

## Typography

The typography leverages **Plus Jakarta Sans** across all roles to achieve a balance between geometric precision and friendly, approachable rounded contours. 

### Typographic Patterns & Styling
- **Headline Rhythm:** Headlines pair ultra-heavy bold weights (`800`) with regular (`400`) phrasing within single sentences to establish conversational emphasis.
- **Ink Highlight Box:** Distinctive editorial words or promotional phrases are wrapped inside an inline solid black container (`#0A0A0A`) with tight padding (`2px 6px`), slight border-radius (`3px`), and rendered in pure white bold text (`#FFFFFF`).
- **Currency Presentation:** The Nigerian Naira symbol (`₦`) is set at the identical baseline, size, and weight as numeric values to preserve scanning speed. Micro-copy for pricing never drops below 12px.

## Layout & Spacing

Designed fundamentally around a 390px mobile viewport canvas. The layout relies on a clean 4-column mobile fluid grid with a fixed outer screen margin of `16px` (`1rem`) and a consistent `16px` (`1rem`) column gutter.

- **Baseline Grid:** A strict 4px base increment governs all component spacing, ensuring vertical alignment across chat threads, item lists, and checkout bottom sheets.
- **Dot-Grid Canvas:** Sections requiring tactile differentiation (featured merchant banners, escrow receipts, product carousels) utilize an ivory background (`#FAFAFA`) overlaid with subtle dots (`#E5E5E5`, 1px diameter, spaced 12px horizontally and vertically).
- **Touch Ergonomics:** All interactive buttons, quantity adjustments, and tap surfaces maintain a minimum target height and width of `44px` (ideally `48px`) to ensure error-free operation in active handheld environments.

## Elevation & Depth

This system renounces artificial light sources, drop shadows, and soft ambient blur. Elevation and architectural hierarchy are established strictly through **tactile graphic demarcation**:

- **2px Ink Borders:** Surfaces, sheet layers, cards, and modal dialogs are defined by crisp, solid `2px #0A0A0A` borders.
- **Physical Sheet Overlays:** Floating action bars and drawer menus sit atop preceding layers with an opaque `#FFFFFF` fill, bordered on all exposed sides by a 2px ink line.
- **Hard Layer Offset (Optional Micro-Accent):** For high-priority primary actions or toast alerts, depth may be represented through a raw 2px solid black hard-drop line offset (no blur, 100% black, translated 3px down and 3px right), reflecting graphic screen-printing registration.
- **Dividers:** Internal list separators utilize a `1px #E5E5E5` rule, while semantic block partitions use full-width `2px #0A0A0A` rules.

## Shapes

The shape system merges pill forms with hand-drawn organic outlines to preserve an illustrative, friendly feel:

- **Buttons & Chips:** Pill-shaped (`roundedness: 3`, minimum border-radius `9999px`) with uniform `2px` black borders. Subtle organic variations can be applied via slight asymmetrical SVG paths or 2px variable border radii (e.g., `255px 15px 225px 15px/15px 225px 15px 255px`) for hero "Learn More" or "Order Now" elements.
- **Cards & Chat Bubbles:** Outer container corners are softened to `12px` or `16px` to maintain a pocket-notebook shape, surrounded completely by `2px` stroke lines.
- **Highlight Badges:** Low-radii (`3px` to `4px`) boxes used for inline typography highlights to contrast sharply against round buttons.

## Components

### Buttons
- **Primary Action:** Solid black background (`#0A0A0A`), crisp white text (`#FFFFFF`), pill-shaped (`9999px`), min-height `48px`, `2px` black border.
- **Secondary Action:** Crisp white background (`#FFFFFF`), solid black text (`#0A0A0A`), `2px #0A0A0A` outline, pill-shaped.
- **Organic "Doodle" Variant:** Enclosed within an imperfect hand-drawn loop outline, with black text centered inside. Used for secondary inline actions and contextual merchant links.

### Escrow & Trust Chips
- **Status Chip:** Rendered in a pale green pill background (`#DCFCE7`) with a solid `1.5px #15803D` border. 
- **Content:** Strict pairing of an icon (e.g., lock, shield, or checkmark in `#15803D`) alongside explicit status copy in deep green (`#15803D`, weight `700`, e.g., "₦ Held in Escrow", "₦ Released"). Never rely on color alone.

### Chat Commerce Bubbles
- **Merchant Message:** Paper white (`#FFFFFF`), `2px #0A0A0A` outline, `14px` border radius with one squared corner indicating speech direction. Dot-grid pattern integrated on order quote attachments.
- **Buyer Message:** Inverted solid black (`#0A0A0A`) with pure white text (`#FFFFFF`), `14px` radius.
- **Product Card inside Chat:** Integrated within the bubble stream; features product thumbnail bordered in `1.5px` ink, title, bold price (`₦45,000`), escrow guarantee badge, and a full-width pill button ("Pay via Escrow").

### Input Fields & Search
- **Text Inputs:** White background, `2px #0A0A0A` border, `12px` roundedness, `48px` minimum height, bold placeholder text in `#737373`. Focus state retains `2px #0A0A0A` with a micro-offset line.
- **Quantity Selector:** Pill container with `2px` border housing tactile `+` and `–` buttons separated by vertical ink rules.

### Cards & Drawers
- **Merchant Catalog Card:** White card base, `2px #0A0A0A` outer stroke, dot-grid canvas background behind product photography, crisp black typography, clear `₦` pricing, and a pill action trigger.
- **Escrow Settlement Drawer:** Slides from viewport base, anchored by `2px` top border, displaying step-by-step transaction milestones with ink checkmarks and green verified badges.