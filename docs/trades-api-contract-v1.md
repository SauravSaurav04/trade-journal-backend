# SelfEdge Trades Module — API Contract & Development Progress v1.0

**Status:** Phases 1–4 Approved; Phase 5 Implemented — Awaiting Manual Testing & Approval  
**Version:** `1.0.0`  
**Base Path:** `/api/v1`  
**Companion OpenAPI Spec:** [`docs/trade-journal-backend.yaml`](./trade-journal-backend.yaml)  
**Database Schema Basis:** Flyway `V1__create_auth_tables.sql` & `V2__create_trading_tables.sql` (no `V3` migration required)

---

## 1. Confirmed Business Decisions

| # | Area | Decision |
|---|------|----------|
| 1 | Scope (Create / Delete) | Out of scope for this milestone. Scope is **View Trade**, **Edit Trade**, and **CSV Export** only. |
| 2 | Date Semantics | `CLOSED` trades use `closed_at`; `OPEN` trades use `opened_at`. Both the `DATE` column (`tradeDate`) and Date Range filtering use this exact rule. |
| 3 | `AVG R:R` Formatting | `OPEN` or NULL `r_multiple` → `—`; break-even (`r_multiple = 0`) → `0 : 0`; positive/negative retain sign and styling (`+1 : 0.53`, `-1 : 0.23`). |
| 4 | Columns Dropdown | 12 default columns (`#`, `Instrument`, `Date`, `Side`, `Qty`, `Fee`, `Swap Fee`, `Entry`, `Exit`, `Risk`, `AVG R:R`, `Net P&L`) + 6 optional hidden-by-default columns (`Status`, `Asset Class`, `Strategy`, `Gross P&L`, `Stop Loss`, `Take Profit`). `Actions` is always visible and non-toggleable. |
| 5 | Strategy Lookup / Editing | Out of scope for this milestone. No strategy lookup API is required. Existing strategy info is included in read/detail/CSV responses. |
| 6 | Additional Filters | Only **Search** and **Date Range** filtering. No `status`, `side`, or `assetClass` filter params or UI dropdowns. |
| 7 | Entry / Exit Price Formatting | Trim trailing zeros with minimum 2 decimal places (`2036.12000000` → `2,036.12`, `1.06862000` → `1.06862`, `1.27340000` → `1.2734`, `49887.40000000` → `49,887.40`). Decimal-safe formatting only. |
| 8 | Default Date Range | Trades page defaults to `ALL_TIME`. Dashboard keeps its existing `TODAY` default. |
| 9 | Archived Accounts | Read-only: View and CSV Export allowed; Edit forbidden (enforced on both backend and frontend). |
| 10 | CSV Export | Exports all standard trade fields independent of visible table columns, respecting selected account, date range, and search. Secure RFC 4180 escaping with formula-injection protection. |
| 11 | Trade Lifecycle & Editing | One-way lifecycle (`OPEN → CLOSED`). Reopening `CLOSED → OPEN` is forbidden. `tradeNumber`, `accountId`, and `userId` are immutable. Server recalculates `grossPnl`, `netPnl`, and `rMultiple` on edit/close. |
| 12 | Sidebar Tagline | Keep existing tagline unchanged: `"Know your edge. Trade with discipline."` |

---

## 2. Phase 1 Endpoints (Read API)

| Method | Path | Purpose | Auth |
|--------|------|---------|------|
| `GET` | `/api/v1/trades` | Paginated, searchable, date-filtered, sortable list of trades for one trading account | Bearer JWT |
| `GET` | `/api/v1/trades/{tradeId}` | Full trade detail record for a single trade owned by the authenticated user | Bearer JWT |

### Phase 2 Endpoints (Edit/Close & CSV Export)
| Method | Path | Purpose | Auth |
|--------|------|---------|------|
| `PATCH` | `/api/v1/trades/{tradeId}` | Partially update or close (`OPEN → CLOSED`) an existing trade; recalculates realized metrics server-side; rejects archived accounts (`409`) and reopening (`409`) | Bearer JWT |
| `GET` | `/api/v1/trades/export` | Export all matching trades as UTF-8 RFC 4180 CSV with 21 standard fields and text formula-injection protection; archived accounts allowed | Bearer JWT |

---

## 3. Authentication, Ownership & Validation Rules

- Requires valid Bearer JWT (`Authorization: Bearer <accessToken>`).
- `userId` is derived exclusively from the JWT principal (`AuthenticatedUser.userId()`).
- Missing or cross-user `accountId` / `tradeId` returns **`404 Not Found`** (IDOR protection).
- Archived accounts are readable via both Phase 1 endpoints; response exposes `accountArchived` for downstream UI read-only handling.
- All numeric monetary/price/quantity/R-multiple fields are serialized as exact decimal strings (`BigDecimal` scale 4 for money & `rMultiple`, scale 8 for prices & `quantity`).
- `tradeDate` is `closedAt` for `CLOSED` trades and `openedAt` for `OPEN` trades (equivalent to `COALESCE(closed_at, opened_at)` under `chk_trades_status_lifecycle`).

### `GET /api/v1/trades` Query Parameters

| Parameter | Required | Type | Default | Constraints |
|-----------|----------|------|---------|-------------|
| `accountId` | Yes | `UUID` | — | Must exist and belong to authenticated user (`404` otherwise). |
| `dateRange` | No | `DashboardDateRange` | `ALL_TIME` | Same 10 values as Dashboard (`ALL_TIME`, `TODAY`, `THIS_WEEK`, `LAST_7_DAYS`, `LAST_30_DAYS`, `LAST_90_DAYS`, `THIS_MONTH`, `LAST_MONTH`, `THIS_YEAR`, `CUSTOM`). |
| `timezone` | No | IANA Zone ID | `UTC` | Validated via `ZoneId.of(...)`. |
| `fromDate` | Conditional | `YYYY-MM-DD` | — | Required for `CUSTOM`; forbidden otherwise (`400`). Must satisfy `fromDate <= toDate`. |
| `toDate` | Conditional | `YYYY-MM-DD` | — | Required for `CUSTOM`; forbidden otherwise (`400`). |
| `search` | No | `String` | — | Optional, max 100 chars (`400` if exceeded). Case-insensitive substring match on `instrument` (SQL wildcard-escaped) OR exact match on `tradeNumber` (supports optional leading `#`, e.g., `#38` or `38`). |
| `sortBy` | No | `TradeSortField` | `TRADE_NUMBER` | Allow-listed: `TRADE_NUMBER`, `INSTRUMENT`, `TRADE_DATE`, `SIDE`, `QUANTITY`, `FEES`, `SWAP_FEE`, `ENTRY_PRICE`, `EXIT_PRICE`, `PLANNED_RISK`, `R_MULTIPLE`, `NET_PNL`, `STATUS`, `ASSET_CLASS`, `STRATEGY`, `GROSS_PNL`, `STOP_LOSS`, `TAKE_PROFIT`. |
| `sortDir` | No | `TradeSortDirection` | `DESC` | `ASC` or `DESC`. Nullable columns always sort `NULLS LAST`; ties break deterministically by `tradeNumber DESC, id DESC` (or `id DESC` when sorted by `TRADE_NUMBER`). |
| `page` | No | `integer` | `0` | Must be `>= 0` (`400` otherwise). |
| `size` | No | `integer` | `10` | Must be `1..100` (`400` otherwise). |

---

## 4. Development Progress Record

| Phase | Title | Status | Database Changes | Approval |
|-------|-------|--------|------------------|----------|
| Phase 1 | Backend Trades Read API & Domain Contract | APPROVED | None | Approved after manual Swagger UI testing (85/85 backend tests passing) |
| Phase 2 | Backend Trade Update (Edit/Close) & CSV Export API | APPROVED | None | Approved after manual testing (96/96 backend tests passing) |
| Phase 3 | Frontend Routing, Trades Shell, API Client & Table View | APPROVED | None | Approved after manual testing including F11 full-screen fix (125/125 frontend tests, 0 lint warnings) |
| Phase 4 | Frontend Search, Date Range, Sorting, Column Toggle & Pagination | APPROVED | None | Approved after manual testing (132/132 frontend tests, 0 lint warnings) |
| Phase 5 | Frontend Trade View Modal, Edit Modal & CSV Export | TESTING | None | Pending manual approval (140/140 frontend tests, 0 lint warnings, build passing) |
| Phase 6 | Full-Stack Verification, Polish & Regression Audit | NOT STARTED | None | Pending |
