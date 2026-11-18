---
inclusion: always
---
# Structure

## Repository (one monorepo named kiosq)
```
kiosq/
  .kiro/
    steering/      # product.md, tech.md, structure.md, escrow-rules.md
    specs/
    hooks/
  backend/
    kiosq/         # Spring Boot app (Maven project)
      pom.xml
      Dockerfile
      src/main/java/com/kiosq/
      src/main/resources/db/migration/
  frontend/        # React + Vite app
    package.json
    vite.config.js
    src/
  README.md
  LICENSE
```

## Backend (package by feature, root package com.kiosq)
- auth, seller, product, order, payment (Flutterwave client and webhook), ledger, dispute, admin, common
- Each feature has: controller, service, repository, entity, dto.
- Database changes only through Flyway files in src/main/resources/db/migration (V1__..., V2__...). Never edit an applied migration.
- Controllers stay thin. Business rules live in services. The order state machine lives in one class.

## Frontend
```
frontend/src/
  pages/        # one file per screen (ProductPage, SellerDashboard, OrderPage, ...)
  components/   # reusable UI pieces
  api/          # all fetch calls to the backend
  lib/          # helpers, for example formatNaira(kobo)
  assets/
```
- Components are PascalCase. Hooks start with use. One component per file.
- Mobile-first. Buyers will mostly open links on phones with weak data, so keep pages light.

## UI style
- Black and white base, rounded cards, green accents for success and WhatsApp actions.
- Format money as N with thousands separators, converted from kobo.
- Use plain English. Say "delivery person", not "rider".
- Show loading, empty and error states on every list and page.
