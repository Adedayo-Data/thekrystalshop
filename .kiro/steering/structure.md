---
inclusion: always
---
# Structure

## Repository (one monorepo named kiosq)
```
kiosq/
  .kiro/
    steering/      # product.md, tech.md, structure.md, escrow-rules.md, security.md, frontend-ui.md
    specs/         # order-lifecycle-escrow, 02-mvp-auth-catalog, ...
    hooks/         # sync-api-types.json, run-unit-tests.json
  backend/
    render.yaml    # Render Blueprint
    kiosq/         # Spring Boot app (Maven project)
      pom.xml
      Dockerfile
      src/main/java/com/kiosq/
      src/main/resources/db/migration/
  frontend/
    kiosq/         # React + TypeScript + Vite app
      package.json
      vite.config.ts
      src/
      stitch_kiosq_whatsapp_commerce_platform/   # design reference only
  README.md
  LICENSE
```

## Backend (package by feature, root package com.kiosq)
- auth, seller, product, order, payment (Flutterwave client and webhook), ledger, audit, dispute, admin, release, notify, security, common
- Each feature has: controller, service, repository, entity, dto.
- Database changes only through Flyway files in src/main/resources/db/migration (V1__..., V2__...). Never edit an applied migration.
- Controllers stay thin. Business rules live in services. The order state machine lives in one class (OrderStateMachine) and is the only writer of order state.

## Frontend (frontend/kiosq/src)
```
src/
  pages/        # one file per screen (ProductPage.tsx, SellerDashboard.tsx, OrderPage.tsx, ...)
  components/   # reusable UI pieces
  api/          # all fetch calls to the backend, one client module, no fetch elsewhere
  types/api.ts  # response and request types mirroring backend DTOs (kept in sync by a hook)
  lib/          # helpers: formatNaira(kobo), parseNairaToKobo(text), cloudinary upload, canvas sticker and collage
  assets/
```
- Components are PascalCase `.tsx`. Hooks start with use. One component per file.
- Mobile-first, 390px canvas. Buyers mostly open links on phones with weak data, so keep pages light.
- The stitch_kiosq_whatsapp_commerce_platform folder is a design reference. Do not import from it and do not ship its HTML, Tailwind CDN script or hot-linked images. Rebuild each screen as React components.
- The Stitch folder holds large PNGs. Keep it out of the Vercel build output.
- Screen-by-screen rules, Coming Soon handling and the upload/canvas flow are in frontend-ui.md.

## UI style
- Follow the Ink & Paper design system in stitch_kiosq_whatsapp_commerce_platform/ink_paper_commerce/DESIGN.md: black ink on paper, 2px black borders, pill buttons, no gradients, Plus Jakarta Sans. Exception: the green accent rule below overrides DESIGN.md.
- Kiosq green (#25D366, with #15803D for text on light backgrounds) is the positive and trust accent: WhatsApp share buttons, success toasts, verified and escrow status badges, active highlights. Primary buttons stay black ink. Green always comes with an icon and words, and errors are never green.
- Money from the API is kobo. Always show it as naira with the shared `formatNaira(kobo)` helper (N with thousands separators). Never show raw kobo.
- Use plain English. Say "delivery person", not "rider".
- Show loading, empty and error states on every list and page.
