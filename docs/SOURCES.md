# Source registry

The registry is **data, not code**. The defaults are in `backend/src/main/resources/sources.json` and are seeded
on the first start (`techpulse seed-sources [file]` upserts by slug). At runtime, admins manage sources through
`/v1/admin/sources`. Companies, categories, URLs, intervals, collection methods, keyword filters and AI usage are all configurable.

## Verified on 2026-12-09
Every endpoint below returned valid data to an automated request with a TechPulse user agent. A full live run
(`./gradlew liveSmoke`) collected **43/43 sources** and processed 4,622 items with 0 failures.

| Kind | Sources |
|---|---|
| RSS/Atom (official) | OpenAI News, Google AI Blog, Google DeepMind, Official Microsoft Blog, Microsoft DevBlogs, Azure Updates, AWS What's New, AWS News Blog, AWS Training & Certification, Google Cloud Blog, NVIDIA Blog, NVIDIA Technical Blog, Engineering at Meta, Apple Developer News, Apple ML Research, Hugging Face Blog, GitHub Blog, GitHub Changelog, Cloudflare Blog, Mistral AI News, Android Developers Blog |
| Research | arXiv cs.AI, cs.LG (keyword-filtered, capped) |
| Security | CISA advisories (RSS), CISA Known Exploited Vulnerabilities (JSON) |
| GitHub Releases API | transformers, ollama, DeepSeek-V3, Kotlin, anthropic-sdk-python, openai-python |
| Job boards (official public APIs) | Greenhouse: Anthropic, Cloudflare, Databricks, Stripe, Scale AI, MongoDB, Razorpay, Groww · Ashby: OpenAI, Cohere, Perplexity · Lever: CRED |

Rate limits: GitHub allows 60 requests/hour without a token and 5,000 with `GITHUB_TOKEN`. Conditional requests that return 304 do not
count against the limit. Greenhouse, Lever and Ashby publish their job-board APIs for exactly this use. The collector
uses about 1 request per source per interval, with at least 1 s between requests to the same host.

## Not available (documented limitations)
| Wanted | Status |
|---|---|
| Anthropic news, xAI news | No official RSS/API (`/rss.xml` returns 404). Anthropic is covered through its GitHub SDK releases and job board. A `web_page` monitor can be added if the site's robots.txt permits it. |
| DeepSeek news | No feed. Covered through GitHub releases. |
| Google, Microsoft, Amazon, Apple, Meta, NVIDIA **careers** | No public official jobs API. Their career sites forbid automated scraping, or protect it with anti-bot measures. **Not collected, by design** (the spec forbids bypassing protections). |
| xAI, DeepMind, Mistral, Hugging Face job boards | Their Greenhouse/Lever/Ashby board tokens returned 404. If one is found, add it with the matching kind. |
| Hackathons (Devpost, MLH) | No official public API. Add a permitted RSS feed if one becomes available. |
| Semantic clustering | Implemented as title-token similarity (no embedding cost). Embedding-based clustering can be added behind the same `DedupDecision` interface. |
| AI model names | Default `gemini-flash-lite-latest` was verified with a real key on 2026-12-09 (`./gradlew aiSmoke`). It is cheaper and less often overloaded than `gemini-flash-latest`, which returned frequent 503 "high demand" errors that day. `gpt-5-mini` (OpenAI) has not been verified. |

## Adding a source
```bash
curl -X POST https://<api>/v1/admin/sources -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{
  "slug":"jobs-acme","name":"Acme careers","company":"acme","category":"jobs","kind":"greenhouse",
  "url":"https://boards-api.greenhouse.io/v1/boards/acme/jobs","fetchIntervalMinutes":240}'
curl -X POST https://<api>/v1/admin/sources/<id>/run -H "Authorization: Bearer $TOKEN"   # test it now
```
Create the company first (`POST /v1/admin/companies {"slug":"acme","name":"Acme"}`) if it is new.
