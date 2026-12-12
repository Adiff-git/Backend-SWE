# AI shopping chat gateway

`POST /api/chat` lets the Frontend talk to the AI shopping assistant. The Frontend never calls
AI-SWE directly: Backend validates the request, forwards it to AI-SWE `POST /api/v1/chat`
(contract revision 0.3.0, `AI-SWE/docs/agent-chat-api-contract.md`), and turns the returned
product IDs into product cards from current catalog data.

Flow: **Frontend → Backend `/api/chat` → AI-SWE `/api/v1/chat` → Backend hydration → Frontend**.

## Access

Public: guests and signed-in customers can both call it. No user identity is sent to AI.
A request carrying an expired or invalid bearer token still receives 401 from the shared bearer
chain, as for other public endpoints. There is no rate limit yet.

## Request (camelCase)

```json
{
  "message": "Laptop for programming under 25 million",
  "sessionId": "session-123",
  "history": [
    { "role": "user", "content": "I need a laptop." },
    { "role": "assistant", "content": "What budget do you have?" }
  ]
}
```

| Field | Rule |
| --- | --- |
| `message` | Required string. Outer whitespace is trimmed, then 1–4,000 characters. |
| `sessionId` | Optional, `null` or omitted; otherwise trimmed to 1–128 characters. Echoed back only. |
| `history` | Optional array, at most 20 messages in completed pairs: user, assistant, user, assistant… Each item has exactly `role` and non-blank `content`. Total content at most 32,000 characters. |

Unknown fields are rejected. AI-SWE is stateless: the Frontend keeps `sessionId` and `history`,
appends a pair only after a successful answer, keeps the last 20 messages, and clears both on
logout or account switch. Reusing a session ID does not restore context.

## Response 200

```json
{
  "requestId": "6c1f0f8e-3a7d-4c55-9a0c-1d2e3f4a5b6c",
  "sessionId": "session-123",
  "answer": "Here are some options…",
  "catalogVerified": true,
  "products": [
    {
      "id": "uuid",
      "name": "string",
      "category": { "...": "..." },
      "primaryImageUrl": "string | null",
      "displayPrice": { "amount": 10000000, "currency": "VND" },
      "representativeVariantId": "uuid",
      "availability": { "status": "IN_STOCK", "availableQuantity": 12 },
      "pricing": { "...": "..." },
      "priceRange": { "...": "..." }
    }
  ]
}
```

- `products` reuses the catalog `ProductListingItem` (same as `/api/recommendations`): at most 3
  products, in the order AI found them, published only, with current price and stock. Products
  that are unpublished or lack a price are skipped. If hydration fails, the answer is still
  returned with `products: []`.
- Out-of-stock products are kept (decided 2026-12-09): `availability.status` is `OUT_OF_STOCK`
  with `availableQuantity: 0`, and the Frontend shows a "Hết hàng" label on that card.
- `catalogVerified=false` means AI's catalog lookups were missing or partly failed. Products may
  still be present; the Frontend must show the answer as not fully verified.
- The `X-Request-Id` header carries the same `requestId`.

## Errors

`application/problem+json` with `requestId` (and `X-Request-Id`). No input or AI body is echoed.

| Status | `detail` | Cause |
| --- | --- | --- |
| 422 | `Invalid chat input` (+ `field`, e.g. `history[2].role`) | Backend validation or malformed JSON |
| 422 | `Invalid conversation input` | AI rejected the conversation (e.g. its context budget) |
| 415 | `Content-Type must be application/json` | Wrong content type |
| 502 | `Invalid shopping assistance response` | AI returned 500/502, another status, or a body outside the contract |
| 503 | `Shopping assistance unavailable` | AI returned 503 or cannot be reached |
| 504 | `Shopping assistance timed out` | No AI answer within the gateway deadline |
| 500 | `Shopping assistance failed` | Unexpected Backend failure |

## Configuration and timeouts

| Property | Environment | Default |
| --- | --- | --- |
| `chat.ai.url` | `CHAT_AI_URL` | `http://127.0.0.1:8001` (Docker dev: `http://host.docker.internal:8001`) |
| `chat.ai.connect-timeout-ms` | `CHAT_AI_CONNECT_TIMEOUT_MS` | `500` |
| `chat.ai.response-timeout-ms` | `CHAT_AI_RESPONSE_TIMEOUT_MS` | `35000` (max 60000) |

Agreed budget: AI tool 5 s, AI agent 30 s, Backend gateway 35 s, Frontend 40 s.

On Linux with native Docker, `host.docker.internal` resolves through `host-gateway`, which does
not reach a port that AI-SWE publishes only on `127.0.0.1`. Either publish AI-SWE on an address
the Docker bridge can reach, run both services on a shared Docker network and set `CHAT_AI_URL`
to the AI service name, or run Backend on the host with the default `http://127.0.0.1:8001`.

## Open decisions

- Service authentication between Backend and AI (AI contract C05): `/api/v1/chat` currently has
  no key; protection relies on AI not being exposed publicly.
- Rate limiting for guest chat.
- Final answer and response size budgets (AI contract C06). Backend caps AI responses at 256 KiB.
