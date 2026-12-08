# 시스템 아키텍처

싸다구의 전체 구조, 핵심 요청 흐름, 배포 파이프라인을 한눈에 볼 수 있게 정리한 문서입니다. 각 설계 결정의 배경과 대안 비교는 [TECHNICAL_REPORT.md](./TECHNICAL_REPORT.md)를 참고하세요.

## 전체 구성도

![싸다구 아키텍처](./assets/images/ssadagu-architecture-light.png)

데이터 구조는 [ERD](./assets/images/ssadagu-erd-light.png)를 참고하세요. 두 그림의 원본은 [assets/diagrams/](./assets/diagrams/)에 있습니다.

```
사용자
 ├─ 웹 브라우저 ──────────────┐
 └─ 모바일 앱 (Expo/RN)        │  ※ 앱은 WebView로 웹을 호스팅하고,
     └─ WebView ──────────────┤     생체인증 등 네이티브 기능만 브릿지로 처리
                              │ HTTPS
                              ▼
                    ┌─────────────────────┐
                    │  Traefik (리버스 프록시, TLS) │
                    └─────────┬───────────┘
        ┌─────────────────────┼──────────────────────┐
        ▼                     ▼                      ▼
  ssadagu-front          ssadagu-back           MinIO (S3 호환)
  Next.js 16 (웹)        Spring Boot 4 (API)    s3.changhee.dev
                              │                 상품 이미지 공개 서빙
        ┌─────────────────────┼──────────────────────┐
        ▼                     ▼                      ▼
     MySQL 8             LLM API                SSAFY 금융망 API
  상품·사용자·채팅·거래    Claude / Groq           가상계좌 · 1원 송금
                        (ai.provider 토글)
```

- 모든 트래픽은 Traefik이 도메인 기준으로 라우팅합니다 (`ssadagu.changhee.dev` → 웹/API, `s3.changhee.dev` → 이미지).
- 백엔드는 검색·상품등록 시 LLM API를, 계좌 인증 시 SSAFY 금융망 API를 호출합니다.
- LLM 제공자는 `ai.provider` 설정값(`claude` | `groq`)으로 재배포 없이 전환할 수 있습니다.

## 저장소 구조

```
ssadagu/
├── Ssadagu-Backend/          # Spring Boot 4.0.3 (Java 21)
│   └── src/main/java/com/twotwo/ssadagu/
│       ├── domain/           # 도메인별 패키지 (아래 참고)
│       └── global/           # 공통 설정·보안·예외 처리
├── Ssadagu-Frontend/         # pnpm + Turborepo 모노레포
│   ├── apps/web/             # Next.js 16 (FSD 아키텍처)
│   ├── apps/native/          # Expo 54 / React Native 0.81
│   └── packages/             # shared(공통 로직) · ui(공통 컴포넌트)
├── docs/                     # 기술 문서
└── Jenkinsfile               # 배포 파이프라인
```

### 백엔드: 도메인 패키지 구조

각 도메인은 `controller / service / repository / entity / dto` 계층으로 구성됩니다.

| 패키지 | 책임 |
|---|---|
| `domain/auth` | 로그인, JWT 발급/갱신 |
| `domain/user` | 사용자, 인증 상태(`UNVERIFIED`/`VERIFIED`/`ACTIVE`) 관리 |
| `domain/account` | 계좌 등록·인증 (계좌번호 AES-GCM 암호화, HMAC 해시로 중복 계좌 차단) |
| `domain/demanddeposit` | SSAFY 금융망 가상계좌 연동 (1원 송금, 거래내역 조회) |
| `domain/product` | 상품 CRUD, AI 메타데이터 추출, AI 검색 |
| `domain/chat` | 채팅방·메시지, STOMP WebSocket |
| `domain/transaction` | 거래(결제 요청/완료) 처리 |

### 프론트엔드: FSD 6계층

```
app → views → widgets → features → entities → shared   (단방향 의존)
```

상위 레이어만 하위를 참조할 수 있습니다. 예를 들어 채팅 기능은 `entities/chat`(모델·API 훅) → `features/chat-messaging`(STOMP 연결·전송) → `widgets/chat-input`(입력 UI) → `views/chat-room`(페이지)으로 조립됩니다. 상세 규칙은 [TECHNICAL_REPORT.md 1장](./TECHNICAL_REPORT.md#1-프론트엔드-구조-설계-fsd-feature-sliced-design) 참고.

## 핵심 요청 흐름

### 1. AI 자연어 검색

```
"검은 맥북 프로 100만원 이하 미개봉" 입력
  │
  ▼ GET /api/v1/products/search
백엔드가 LLM 호출 (검색어 → 구조화 필터 변환)
  │   { brand, productName, colors, maxPrice, condition, ... }
  │   + 동의어 확장 (맥북/MacBook/애플, 검정/블랙/미드나이트)
  ▼
화이트리스트 검증 (condition·tradeType·sort·category는
  허용된 값만 통과 — LLM 출력이 SQL에 직접 들어가는 경로 없음)
  ▼
JPA Specification으로 단일 파라미터화 쿼리 실행 → 결과 반환

⚠ LLM 호출 실패(타임아웃·rate limit) 시: 빈 필터 반환
   → 일반 키워드 검색으로 자동 폴백 (검색 기능은 중단되지 않음)
```

### 2. 상품 등록 (검색을 위한 사전 인덱싱)

```
상품 등록 (제목·설명·이미지 최대 3장)
  ▼
이미지 → MinIO 업로드 (공개 URL 반환)
  ▼
LLM 메타데이터 추출 (텍스트 + 이미지 분석)
  │   브랜드 / 제품명 / 색상(실제 표현 + 정규화 색상) / 상태 / 검색 동의어
  ▼
product 테이블의 인덱싱 컬럼에 미리 저장
  → 검색 시점에는 LLM이 쿼리 분석만 하면 됨 (상품 재분석 불필요)
```

검색 품질은 실측으로 검증했습니다: 복합조건 정밀도·재현율 100%, 표현 변형 매칭 83%. → [AI_SEARCH_VALIDATION_REPORT.md](./AI_SEARCH_VALIDATION_REPORT.md)

### 3. 실시간 채팅

```
클라이언트 ── WebSocket 연결 (/ws-stomp, SockJS fallback)
  │
  ▼ 메시지 발행 (/pub/chat/message)
Spring Simple Message Broker
  ├─ MySQL 저장 (chat_messages) + 채팅방 갱신 (마지막 메시지·안 읽은 수)
  └─ 3개 채널 동시 브로드캐스트
       ├─ /sub/chat/room/{roomId}    → 채팅방 화면
       ├─ /sub/chat/user/{buyerId}   → 구매자 채팅 목록 갱신
       └─ /sub/chat/user/{sellerId}  → 판매자 채팅 목록 갱신
```

- 메시지 타입 9종: 텍스트·이미지·위치공유·결제요청/성공/실패·입장/퇴장·시스템
- 이전 메시지는 커서 기반 페이지네이션으로 30건씩 로드
- Redis 없이 MySQL 직접 영속화를 선택한 이유와 한계는 [TECHNICAL_REPORT.md 2장](./TECHNICAL_REPORT.md#2-채팅-구현-redis-대신-mysql-선택) 참고

### 4. 인증 상태 머신

```
가입/로그인 (JWT)          동네 인증 (위치)         계좌 인증 (1원 송금)
      │                       │                        │
      ▼                       ▼                        ▼
  UNVERIFIED ──────────→  VERIFIED ──────────────→  ACTIVE
  채팅·거래 불가            제한적 이용                전체 기능
```

- 모든 API 요청은 인증 상태 체크 필터(`VerificationFilter`)를 거치며, 상태에 맞지 않는 요청은 해당 인증 페이지로 유도됩니다.
- 계좌 인증: 백엔드가 사용자 계좌로 1원을 송금(메모에 인증번호 포함) → 사용자가 입금 내역의 인증번호 입력 → 계좌 실명 확인 완료.
- 모바일 앱 재진입 시 생체 인증(Face ID/지문): 웹이 `postMessage`로 요청 → 네이티브 브릿지가 `expo-local-authentication` 호출 → 결과를 웹으로 반환.

## 배포 파이프라인

```
GitHub (master 병합)
  ▼
Jenkins: git pull → docker compose up -d --build ssadagu-back ssadagu-front
  ▼
Traefik이 새 컨테이너로 라우팅 (TLS 자동 처리)
```

모든 서비스(웹·API·MySQL·MinIO·Jenkins·Traefik)는 단일 서버에서 Docker 컨테이너로 운영됩니다.

## 현재 한계와 확장 경로

| 한계 | 원인 | 확장 시 전환 경로 |
|---|---|---|
| 채팅이 단일 서버에서만 동작 | Spring Simple Message Broker는 서버 간 메시지 공유 불가 | Redis Pub/Sub 외부 브로커로 교체 |
| 검색 응답에 LLM 레이턴시 추가 | 같은 검색어 필터는 1시간 메모리 캐시, 처음 보는 검색어는 LLM 호출 | 서버 여러 대면 공유 캐시, 디바운싱 |
| LLM rate limit 시 메타데이터 누락 | 무료 티어 TPM 한도 | 등록 시 추출 실패 건 비동기 재시도 큐 |
| 상품 이미지 URL 공개 접근 | LLM이 이미지를 분석하려면 공개 URL 필요 | 서명된 URL(presigned) + LLM 호출 시에만 발급 |
