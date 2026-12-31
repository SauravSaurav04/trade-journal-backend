# SelfEdge Dashboard Backend API Contract v1.0

**Status:** Approved Contract (Documentation Only — Implementation Pending)  
**Version:** `1.0.0`  
**Base Path:** `/api/v1`  
**Companion OpenAPI Spec:** [`docs/trade-journal-backend.yaml`](./trade-journal-backend.yaml)  
**Database Schema Basis:** Flyway `V1__create_auth_tables.sql` & `V2__create_trading_tables.sql` (no `V3` required)

---

## 1. Endpoints Overview

| Method | Path | Purpose | Auth |
|--------|------|---------|------|
| `GET` | `/api/v1/trading-accounts` | List all trading accounts (active first, then archived) for account selection | Bearer JWT |
| `GET` | `/api/v1/dashboard/summary` | KPI cards and performance summary for one account and date range | Bearer JWT |
| `GET` | `/api/v1/dashboard/pnl-curve` | Timezone-aware daily cumulative P&L and equity curve | Bearer JWT |
| `GET` | `/api/v1/dashboard/trade-pnl-curve` | Individual closed trades and their realized net P&L | Bearer JWT |
| `GET` | `/api/v1/dashboard/trade-outcomes` | Win / loss / break-even counts, percentages, and averages | Bearer JWT |
| `GET` | `/api/v1/dashboard/recent-trades` | Latest 5 trades (`OPEN` and `CLOSED`) for the selected account | Bearer JWT |

---

## 2. Authentication, Authorization & Ownership Rules

- Every endpoint requires a valid Bearer JWT access token in the `Authorization` header:
  `Authorization: Bearer <accessToken>`
- **User identity is derived exclusively from the authenticated JWT principal** (`AuthenticatedUser.userId()`).
- Request parameters, path segments, headers, or bodies **must never** supply or override `userId`. If a client passes an unknown `userId` query parameter, it is ignored.
- Every database query is strictly scoped by `user_id = :authenticatedUserId`.
- Every `/api/v1/dashboard/*` endpoint requires a single `accountId` (`UUID`) and validates ownership via `trading_accounts (id, user_id)`.
- **IDOR protection:** When `accountId` does not exist **or** belongs to another user, the API returns **`404 Not Found`** (not `403 Forbidden`) to prevent account-ID enumeration.
- **No entity leakage:** Responses use dedicated DTOs only and never expose `User`, `passwordHash`, or authentication metadata.
- **Multi-currency isolation:** All dashboard metrics are scoped strictly to a single trading account. Aggregation across multiple accounts or currencies is prohibited.

---

## 3. Account Selection Rules

1. `GET /api/v1/trading-accounts` returns **both active and archived** accounts belonging to the authenticated user.
2. Deterministic server-side ordering: **`archived ASC, created_at ASC, id ASC`** (active accounts always appear first).
3. Frontend default selection behavior:
   - Select the **first active** (`archived == false`) account.
   - If no active account exists, select the **first archived** (`archived == true`) account.
   - If the account list is empty, show an empty-state prompt (do not call dashboard endpoints without `accountId`).
4. **Archived accounts remain readable** across all dashboard endpoints for historical analytics.
5. Every dashboard response echoes `accountId` and `currency` (3-character uppercase ISO code from `trading_accounts.currency`) so the frontend can detect stale responses when switching accounts.

---

## 4. Monetary & Numeric Representation

- All backend and SQL calculations use **`BigDecimal` / PostgreSQL `NUMERIC`** exclusively. Floating-point types (`float`, `double`) are **never** used for financial math.
- **All monetary JSON response values are serialized as decimal strings** (preserving database precision/scale and preventing JavaScript IEEE-754 precision loss).
- Final **percentage** and **ratio** values are also serialized as decimal strings rounded to **scale 2** using **`RoundingMode.HALF_UP`**.
- **Counts** (`wins`, `losses`, `breakEven`, `totalClosedTrades`, `openTradesCount`, `tradeCount`) are JSON integers.
- Nullable metrics return JSON `null` when undefined (never `NaN`, `"NaN"`, `Infinity`, or `"Infinity"`).
- `plannedRisk` exposes the stored non-negative `trades.planned_risk` amount in `trading_accounts.currency` with 4 decimal places. It is nullable for both `OPEN` and `CLOSED` trades: an unset risk returns JSON `null`, while an explicitly recorded zero risk returns `"0.0000"`.

| Field Category | JSON Type | Scale | Rounding |
|----------------|-----------|-------|----------|
| Balances, Net/Gross P&L, Fees, Swap Fees, Planned Risk (`plannedRisk`), Expectancy, Drawdown Amount, Gross Profit/Loss, Average Win/Loss | `string` | `4` (matches `NUMERIC(19,4)`) | `HALF_UP` (for derived averages/expectancy) |
| Prices (`entryPrice`, `exitPrice`), `quantity` | `string` | `8` (matches `NUMERIC(19,8)`) | Exact stored value |
| `rMultiple` | `string` | `4` (matches `NUMERIC(10,4)`) | Exact stored value |
| Percentages & Ratios (`winRate`, `winPercent`, `lossPercent`, `breakEvenPercent`, `returnPercent`, `maxDrawdownPercent`, `riskRewardRatio`, `profitFactor`) | `string` | `2` | `HALF_UP` |
| Counts | `integer` | — | Exact |

---

## 5. Date Range & Timezone Semantics

Applies to:
- `GET /api/v1/dashboard/summary`
- `GET /api/v1/dashboard/pnl-curve`
- `GET /api/v1/dashboard/trade-pnl-curve`
- `GET /api/v1/dashboard/trade-outcomes`

*(Does **not** apply to `GET /api/v1/dashboard/recent-trades`, which always returns the latest 5 trades for the account regardless of date range.)*

### Query Parameters

| Parameter | Required | Type | Default | Description |
|-----------|----------|------|---------|-------------|
| `accountId` | Yes | `UUID` | — | Selected trading account ID. |
| `dateRange` | No | enum | `TODAY` | One of the 10 supported date range presets below. |
| `timezone` | No | IANA Zone ID | `UTC` | Validated via `ZoneId.of(...)` (e.g., `UTC`, `America/New_York`, `Asia/Kolkata`, `Europe/London`). |
| `fromDate` | Conditional | `YYYY-MM-DD` | — | **Required** if `dateRange=CUSTOM`; **forbidden** for all other values (`400`). Inclusive local calendar start date. |
| `toDate` | Conditional | `YYYY-MM-DD` | — | **Required** if `dateRange=CUSTOM`; **forbidden** for all other values (`400`). Inclusive local calendar end date (`fromDate <= toDate`). |

### Half-Open Interval Rule `[from, to)`

All resolved ranges convert local calendar dates in `timezone` into UTC `Instant` bounds using a **half-open interval**:

- `closed_at >= from` (inclusive)
- `closed_at < to` (exclusive)

### Supported `dateRange` Options

Let `today = LocalDate.now(zoneId)`.

| `dateRange` Value | Local Calendar Definition | Start Date (inclusive) | End Date (exclusive) |
|-------------------|---------------------------|------------------------|----------------------|
| `TODAY` *(default)* | Current local calendar day | `today` | `today.plusDays(1)` |
| `THIS_WEEK` | Current ISO week (Monday–Sunday) | `today.with(previousOrSame(MONDAY))` | `start.plusWeeks(1)` |
| `LAST_7_DAYS` | Today + preceding 6 calendar days | `today.minusDays(6)` | `today.plusDays(1)` |
| `LAST_30_DAYS` | Today + preceding 29 calendar days | `today.minusDays(29)` | `today.plusDays(1)` |
| `LAST_90_DAYS` | Today + preceding 89 calendar days | `today.minusDays(89)` | `today.plusDays(1)` |
| `THIS_MONTH` | Current calendar month | `today.withDayOfMonth(1)` | `start.plusMonths(1)` |
| `LAST_MONTH` | Previous calendar month | `today.minusMonths(1).withDayOfMonth(1)` | `today.withDayOfMonth(1)` |
| `THIS_YEAR` | Current calendar year | `today.withDayOfYear(1)` | `start.plusYears(1)` |
| `ALL_TIME` | Entire available trading history | `null` (unbounded) | `null` (unbounded) |
| `CUSTOM` | User-selected local calendar dates | `fromDate` | `toDate.plusDays(1)` |

### Daylight-Saving Time (DST) Safety

- **Never** compute calendar boundaries by adding/subtracting fixed 24-hour durations (`Duration.ofHours(24)`).
- Always convert local calendar boundaries using `localDate.atStartOfDay(zoneId).toInstant()`.
  - Spring-forward example (`America/New_York`, `2026-03-08`): `[2026-03-08T05:00:00Z, 2026-03-09T04:00:00Z)` (23 hours).
  - Fall-back example (`America/New_York`, `2026-11-01`): `[2026-11-01T04:00:00Z, 2026-11-02T05:00:00Z)` (25 hours).
- `atStartOfDay(zoneId)` safely handles zones where `00:00` is skipped during a DST gap by resolving to the first valid instant of that calendar day.

### Echoed `period` Object

Responses for `summary`, `pnl-curve`, and `trade-outcomes` echo the resolved UTC period:

```json
{
  "dateRange": "THIS_MONTH",
  "timezone": "UTC",
  "from": "2026-12-01T00:00:00Z",
  "to": "2027-01-01T00:00:00Z"
}
```

For `ALL_TIME`, `from` and `to` are `null`.

---

## 6. Financial Calculation Rules & Edge Cases

### Data Scope & Currency Integrity

Per revised `V2__create_trading_tables.sql`:
- `gross_pnl`, `net_pnl`, `fees`, `swap_fee`, and `planned_risk` are stored directly in `trading_accounts.currency` (no `contract_multiplier`, `quote_currency`, or `pnl_conversion_rate` columns exist).
- Known simplifications:
  - Raw P&L uses `(exitPrice - entryPrice) * quantity` for `BUY` and `(entryPrice - exitPrice) * quantity` for `SELL` with no contract multiplier or lot-size convention.
  - Currency conversion is out of scope; cross-currency instrument P&L is not converted into `trading_accounts.currency`.
- `net_pnl = gross_pnl - fees - swap_fee` (positive `swap_fee` is a charge; negative `swap_fee` is a credit).
- Dashboard calculations **must never** subtract `fees` or `swap_fee` from `net_pnl` again.
- Realized performance metrics (`summary`, `pnl-curve`, `trade-outcomes`) use **`status = 'CLOSED'`** trades only, filtered by `closed_at` in `[from, to)`.
- **`OPEN` trades** have `NULL` exit/closing/P&L/`r_multiple` values and are **excluded** from realized KPIs, outcomes, and P&L curve. They are reflected in:
  - `summary.openTradesCount`: current total count of `OPEN` trades on the selected account (independent of date range).
  - `recent-trades`: includes both `OPEN` and `CLOSED` trades.

### Trade Outcome Classification

Evaluated on **`net_pnl`** (after trading fees and swap fees, in account currency):
- **Win:** `net_pnl > 0` → count $W$, sum $S_W = \sum_{t:\,\text{net\_pnl} > 0} \text{net\_pnl}$
- **Loss:** `net_pnl < 0` → count $L$, positive magnitude sum $S_L = \left|\sum_{t:\,\text{net\_pnl} < 0} \text{net\_pnl}\right|$
- **Break-even:** `net_pnl = 0` → count $BE$
- **Total closed trades:** $N = W + L + BE$

### Exact Formulas

| Metric | Formula | Zero / Undefined Edge Cases |
|--------|---------|-----------------------------|
| **Net P&L** | $\sum_{t \in \text{closed}} t.\text{net\_pnl}$ | `"0.0000"` when $N = 0$. |
| **Gross P&L** | $\sum_{t \in \text{closed}} t.\text{gross\_pnl}$ | `"0.0000"` when $N = 0$. Pre-fees and pre-swap-fees total. |
| **Total Fees** | $\sum_{t \in \text{closed}} t.\text{fees}$ | `"0.0000"` when $N = 0$. |
| **Total Swap Fees** | $\sum_{t \in \text{closed}} t.\text{swap\_fee}$ | `"0.0000"` when $N = 0$. Positive = net charge; negative = net credit. |
| **Starting Balance** | $B_0 + \sum_{\text{closed},\, t.\text{closed\_at} < \text{from}} t.\text{net\_pnl}$ | Equals `trading_accounts.initial_balance` ($B_0$) when `dateRange=ALL_TIME` or no trades closed prior to `from`. *(V2 has no deposits/withdrawals ledger; balance reflects `initial_balance + realized closed net_pnl` only.)* |
| **Ending Balance** | $\text{startingBalance} + \text{netPnl}$ | Equals `startingBalance` when $N = 0$. |
| **Return (%)** | $\frac{\text{netPnl}}{\text{startingBalance}} \times 100$ | `null` if `startingBalance <= 0`. `"0.00"` if `startingBalance > 0` and $N = 0$. |
| **Win Rate (%)** | $\frac{W}{W + L + BE} \times 100$ | `null` when $N = 0$. Identical to `trade-outcomes.winPercent`. |
| **Loss (%)** | $\frac{L}{W + L + BE} \times 100$ | `null` when $N = 0$. |
| **Break-Even (%)** | $\frac{BE}{W + L + BE} \times 100$ | `null` when $N = 0$. |
| **Average Win** | $\frac{S_W}{W}$ | `null` when $W = 0$. Net of fees and swap fees. |
| **Average Loss** | $\frac{S_L}{L}$ (positive magnitude) | `null` when $L = 0$. Net of fees and swap fees. |
| **Risk-to-Reward Ratio** | $\frac{\text{averageWin}}{\text{averageLoss}}$ (realized) | `null` when $W = 0$ or $L = 0$. |
| **Profit Factor** | $\frac{S_W}{S_L}$ | If $S_L = 0 \land S_W > 0$: `profitFactor = null`, `profitFactorInfinite = true`. If $S_L = 0 \land S_W = 0$: `profitFactor = null`, `profitFactorInfinite = false`. Otherwise `profitFactor = (S_W / S_L)` (scale 2, `HALF_UP`), `profitFactorInfinite = false`. |
| **Expectancy** | $\frac{\text{netPnl}}{N} = \left(\frac{W}{N}\cdot\text{averageWin}\right) - \left(\frac{L}{N}\cdot\text{averageLoss}\right)$ | `null` when $N = 0$. In account currency per closed trade. |
| **Maximum Drawdown** | See trade-level algorithm below. | Amount `"0.0000"` when $N = 0$ or equity never drops below its prior peak. Percent `"0.00"` when `startingBalance > 0` and no drawdown; `null` if no positive peak ever occurs (`Peak_i <= 0`). |

> **Terminology note on `trade-outcomes.grossProfit` / `grossLoss`:** Following standard trading-analytics terminology, `grossProfit` is $S_W$ (sum of positive `net_pnl` trades) and `grossLoss` is $S_L$ (positive magnitude of negative `net_pnl` trades). They are **net of fees and swap fees per trade** so that `grossProfit - grossLoss == netPnl` and `grossProfit / grossLoss == profitFactor`. By contrast, `summary.grossPnl` is the pre-fees and pre-swap-fees sum of `trades.gross_pnl` across all closed trades.

### Maximum Drawdown Algorithm (Trade-Level Realized Equity Sequence)

Maximum drawdown **must** be computed from **chronologically ordered individual closed trades** (never solely from daily bucket aggregates, which hide intraday drawdowns that recover before end-of-day):

1. Take all `CLOSED` trades for `(user_id, account_id)` in `[from, to)`, ordered deterministically by **`closed_at ASC, id ASC`**.
2. Anchor the initial equity point **before the first trade in the window**:
   - $E_0 = \text{startingBalance}$
   - $\text{Peak}_0 = E_0$
3. For each closed trade $i = 1 \dots N$:
   - $E_i = E_{i-1} + t_i.\text{net\_pnl}$
   - $\text{Peak}_i = \max(\text{Peak}_{i-1}, E_i)$
   - $DD_i = \text{Peak}_i - E_i \ge 0$
   - $DD\%_i = \begin{cases} \frac{DD_i}{\text{Peak}_i} \times 100 & \text{if } \text{Peak}_i > 0 \\ \text{null} & \text{if } \text{Peak}_i \le 0 \end{cases}$
4. Return:
   - `maxDrawdownAmount` = $\max(0,\; \max_i DD_i)$ (scale 4)
   - `maxDrawdownPercent` = $\max_i DD\%_i$ (scale 2, `HALF_UP`), or `"0.00"` if $N = 0 \land \text{startingBalance} > 0$, or `null` if no positive peak exists.

Anchoring at $E_0 = \text{startingBalance}$ guarantees a losing first trade (e.g., `$25,000.0000 → $24,500.0000`) produces a drawdown of `$500.0000` (`"2.00%"`), not `$0.0000`.

### P&L Curve Rules

- Groups `CLOSED` trades in `[from, to)` by local calendar date in the requested `timezone` (default `UTC`).
- Ordered chronologically **ascending** (`date ASC`).
- Only days with at least one closed trade appear in `points` (days with zero trades are omitted; empty period returns `points: []` with `startingBalance == endingBalance`).
- `cumulativeNetPnl` resets to `0` at the start of the requested period (`from`), while `equity = startingBalance + cumulativeNetPnl` incorporates prior realized P&L.

---

## 7. Endpoint Specifications & Example Responses

### 7.1 `GET /api/v1/trading-accounts`

Returns all accounts belonging to the authenticated user, ordered by `archived ASC, created_at ASC, id ASC`.

**Response `200 OK`:**
```json
{
  "accounts": [
    {
      "id": "11111111-1111-1111-1111-111111111111",
      "name": "Interactive Brokers Margin",
      "broker": "Interactive Brokers",
      "accountType": "LIVE",
      "currency": "USD",
      "initialBalance": "25000.0000",
      "archived": false,
      "createdAt": "2026-10-01T12:00:00Z",
      "updatedAt": "2026-10-01T12:00:00Z"
    },
    {
      "id": "55555555-5555-5555-5555-555555555555",
      "name": "Old Funded Eval",
      "broker": "Topstep",
      "accountType": "FUNDED",
      "currency": "USD",
      "initialBalance": "50000.0000",
      "archived": true,
      "createdAt": "2026-06-15T09:00:00Z",
      "updatedAt": "2026-09-30T18:00:00Z"
    }
  ]
}
```

### 7.2 `GET /api/v1/dashboard/summary`

**Query:** `?accountId={uuid}&dateRange=THIS_MONTH&timezone=UTC`

**Response `200 OK`:**
```json
{
  "accountId": "11111111-1111-1111-1111-111111111111",
  "currency": "USD",
  "period": {
    "dateRange": "THIS_MONTH",
    "timezone": "UTC",
    "from": "2026-12-01T00:00:00Z",
    "to": "2027-01-01T00:00:00Z"
  },
  "netPnl": "1245.5000",
  "grossPnl": "1310.0000",
  "totalFees": "64.5000",
  "totalSwapFees": "0.0000",
  "winRate": "58.33",
  "riskRewardRatio": "1.30",
  "profitFactor": "2.27",
  "profitFactorInfinite": false,
  "totalClosedTrades": 12,
  "openTradesCount": 2,
  "performance": {
    "startingBalance": "25000.0000",
    "endingBalance": "26245.5000",
    "expectancy": "103.7917",
    "returnPercent": "4.98",
    "maxDrawdownAmount": "420.0000",
    "maxDrawdownPercent": "1.63"
  }
}
```

### 7.3 `GET /api/v1/dashboard/pnl-curve`

**Query:** `?accountId={uuid}&dateRange=THIS_MONTH&timezone=UTC`

**Response `200 OK`:**
```json
{
  "accountId": "11111111-1111-1111-1111-111111111111",
  "currency": "USD",
  "period": {
    "dateRange": "THIS_MONTH",
    "timezone": "UTC",
    "from": "2026-12-01T00:00:00Z",
    "to": "2027-01-01T00:00:00Z"
  },
  "startingBalance": "25000.0000",
  "endingBalance": "26245.5000",
  "points": [
    {
      "date": "2026-12-02",
      "tradeCount": 2,
      "dailyNetPnl": "320.0000",
      "cumulativeNetPnl": "320.0000",
      "equity": "25320.0000"
    },
    {
      "date": "2026-12-03",
      "tradeCount": 1,
      "dailyNetPnl": "-180.5000",
      "cumulativeNetPnl": "139.5000",
      "equity": "25139.5000"
    },
    {
      "date": "2026-12-05",
      "tradeCount": 3,
      "dailyNetPnl": "610.0000",
      "cumulativeNetPnl": "749.5000",
      "equity": "25749.5000"
    },
    {
      "date": "2026-12-10",
      "tradeCount": 2,
      "dailyNetPnl": "-420.0000",
      "cumulativeNetPnl": "329.5000",
      "equity": "25329.5000"
    },
    {
      "date": "2026-12-18",
      "tradeCount": 4,
      "dailyNetPnl": "916.0000",
      "cumulativeNetPnl": "1245.5000",
      "equity": "26245.5000"
    }
  ]
}
```

### 7.4 `GET /api/v1/dashboard/trade-outcomes`

**Query:** `?accountId={uuid}&dateRange=THIS_MONTH&timezone=UTC`

**Response `200 OK`:**
```json
{
  "accountId": "11111111-1111-1111-1111-111111111111",
  "currency": "USD",
  "period": {
    "dateRange": "THIS_MONTH",
    "timezone": "UTC",
    "from": "2026-12-01T00:00:00Z",
    "to": "2027-01-01T00:00:00Z"
  },
  "totalClosedTrades": 12,
  "wins": 7,
  "losses": 4,
  "breakEven": 1,
  "winPercent": "58.33",
  "lossPercent": "33.33",
  "breakEvenPercent": "8.33",
  "averageWin": "317.8571",
  "averageLoss": "244.8750",
  "grossProfit": "2225.0000",
  "grossLoss": "979.5000"
}
```

### 7.5 `GET /api/v1/dashboard/recent-trades`

**Query:** `?accountId={uuid}` *(fixed at latest 5 trades; includes `OPEN` and `CLOSED`; ordered by `opened_at DESC, id DESC`)*

**Response `200 OK`:**
```json
{
  "accountId": "11111111-1111-1111-1111-111111111111",
  "currency": "USD",
  "trades": [
    {
      "id": "22222222-2222-2222-2222-222222222222",
      "tradeNumber": 2,
      "instrument": "AAPL",
      "assetClass": "STOCK",
      "side": "BUY",
      "status": "CLOSED",
      "strategyId": "33333333-3333-3333-3333-333333333333",
      "strategyName": "Opening Range Breakout",
      "entryPrice": "190.50000000",
      "exitPrice": "195.00000000",
      "quantity": "50.00000000",
      "fees": "2.5000",
      "swapFee": "0.0000",
      "plannedRisk": "100.0000",
      "netPnl": "222.5000",
      "rMultiple": "2.2250",
      "openedAt": "2026-12-27T14:35:00Z",
      "closedAt": "2026-12-27T16:10:00Z"
    },
    {
      "id": "44444444-4444-4444-4444-444444444444",
      "tradeNumber": 3,
      "instrument": "EUR/USD",
      "assetClass": "FOREX",
      "side": "SELL",
      "status": "OPEN",
      "strategyId": null,
      "strategyName": null,
      "entryPrice": "1.08451234",
      "exitPrice": null,
      "quantity": "100000.00000000",
      "fees": "7.5000",
      "swapFee": "-1.2500",
      "plannedRisk": null,
      "netPnl": null,
      "rMultiple": null,
      "openedAt": "2026-12-28T09:00:00Z",
      "closedAt": null
    }
  ]
}
```

### 7.6 `GET /api/v1/dashboard/trade-pnl-curve`

Returns individual `CLOSED` trades and their realized `net_pnl` (no daily or cumulative aggregation) for a single trading account within the resolved half-open `[from, to)` period in the requested IANA timezone.

**Query:** `?accountId={uuid}&dateRange=ALL_TIME&timezone=UTC`

*(Supports the same query parameters as `summary`, `pnl-curve`, and `trade-outcomes`: `accountId` (required UUID), `dateRange` (optional, default `TODAY`), `timezone` (optional, default `UTC`), `fromDate`/`toDate` (required when `dateRange=CUSTOM`, forbidden otherwise).)*

**Filtering & Ordering:**
- Scoped strictly to `user_id = :authenticatedUserId` and `account_id = :accountId` (archived accounts remain readable).
- Includes `status = 'CLOSED'` trades with non-null `net_pnl` and `closed_at` within `[from, to)` (unbounded when `dateRange=ALL_TIME`).
- Ordered deterministically ascending by `closedAt ASC, id ASC`.

**Response `200 OK`:**
```json
{
  "accountId": "11111111-1111-1111-1111-111111111111",
  "currency": "USD",
  "period": {
    "dateRange": "ALL_TIME",
    "timezone": "UTC",
    "from": null,
    "to": null
  },
  "trades": [
    {
      "id": "22222222-2222-2222-2222-222222222222",
      "instrument": "EURUSD",
      "netPnl": "-15.0000",
      "closedAt": "2026-12-01T10:30:00Z"
    },
    {
      "id": "33333333-3333-3333-3333-333333333333",
      "instrument": "AAPL",
      "netPnl": "120.5000",
      "closedAt": "2026-12-02T15:00:00Z"
    }
  ]
}
```

---

## 8. Error Responses (`ApiError` Envelope)

All errors conform to the existing `ApiError` structure (`timestamp`, `status`, `error`, `message`, `path`, optional `fieldErrors`):

| Status | Trigger | Example `message` |
|--------|---------|-------------------|
| `400 Bad Request` | Missing `accountId`, malformed UUID, invalid `dateRange`, invalid IANA `timezone`, missing `fromDate`/`toDate` for `CUSTOM`, `fromDate > toDate`, or `fromDate`/`toDate` supplied with a non-`CUSTOM` range | `"Invalid date range parameters."` |
| `401 Unauthorized` | Missing, invalid, or expired Bearer JWT | `"Authentication is required to access this resource."` |
| `403 Forbidden` | Authenticated caller lacks permission | `"You do not have permission to access this resource."` |
| `404 Not Found` | `accountId` does not exist **or** belongs to another user | `"Trading account was not found."` |
| `500 Internal Server Error` | Unhandled server error (no internal details exposed) | `"An unexpected error occurred."` |

---

## 9. Query & Performance Guidelines for Implementation

1. **No unbounded `List<Trade>` loading in Java:** `summary`, `trade-outcomes`, `pnl-curve`, prior P&L, and trade-level maximum drawdown should execute in PostgreSQL using aggregate queries and window functions.
2. **Existing V2 index coverage:** `idx_trades_user_account_closed_at (user_id, account_id, closed_at)` covers all closed-trade dashboard queries without requiring a `V3` migration.
3. **Recent trades:** Reuse `TradeRepository.findRecentByUserIdAndAccountIdWithDetails(userId, accountId, PageRequest.of(0, 5))` (`@EntityGraph(attributePaths = {"account", "strategy"})`, no `user` fetch, deterministic `opened_at DESC, id DESC`).
4. **Exception handler prerequisite:** During Phase 2 implementation, add `GlobalExceptionHandler` support for `MissingServletRequestParameterException` (`400`), `MethodArgumentTypeMismatchException` (`400`), and a `ResourceNotFoundException` (`404`).
5. **PostgreSQL 16.2 verification:** Validate timezone-aware daily grouping (`AT TIME ZONE`) and window-function drawdown queries directly against real PostgreSQL 16.2 in addition to H2.
