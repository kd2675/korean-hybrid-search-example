# 한국어 하이브리드 검색 예제

같은 한국어 질의를 BM25와 하이브리드 검색으로 실행해 결과를 비교하는 예제입니다. OpenSearch의 Nori 분석기가 단어를 처리하고, BGE-M3가 문장을 벡터로 변환합니다. OpenSearch는 두 결과의 순위를 RRF로 결합합니다. MySQL에는 검색에 사용할 가상 기사만 들어 있습니다.

## 실행

Docker와 `up --wait`를 지원하는 Docker Compose가 필요합니다. 첫 실행에는 OpenSearch 이미지, Nori 플러그인, BGE-M3 모델을 받습니다. API는 `127.0.0.1:18081`에서 열립니다.

```bash
docker compose up -d --build --wait --wait-timeout 400
curl -fsS http://127.0.0.1:18081/actuator/health/readiness
```

ARM64에서는 `TEI_IMAGE=ghcr.io/huggingface/text-embeddings-inference:cpu-arm64-1.10`을 지정합니다. 포트나 이미지 설정을 저장하려면 `.env.example`을 `.env`로 복사합니다. Linux에서 OpenSearch 시작 로그에 `vm.max_map_count` 오류가 나오면 [OpenSearch 설치 문서](https://docs.opensearch.org/2.19/install-and-configure/install-opensearch/docker/)에 따라 Docker 호스트 설정을 확인합니다.

## 같은 질의 비교하기

아래 두 요청에서 `mode`만 바꿉니다. BM25 검색은 질의의 단어를 사용합니다. 예제의 하이브리드 검색은 가상 기사 「미 정부, 대중 첨단 반도체 수출 통제 강화」를 벡터 후보에도 넣습니다.

```bash
body='{"text":"미국이 중국에 AI 칩을 못 팔게 하는 조치","size":5}'
for mode in BM25 HYBRID; do
  curl -fsS "http://127.0.0.1:18081/api/news/search?mode=$mode" \
    -H 'Content-Type: application/json' -d "$body"
  printf '\n'
done
```

응답의 `mode`는 실제 처리 방식입니다.

| 값 | 처리 방식 |
| --- | --- |
| `bm25` | BM25를 직접 선택했거나, 벡터를 끈 상태이거나, 단일 검색어·정확 조건으로 조회 |
| `hybrid` | Nori/BM25와 BGE-M3 벡터 후보를 RRF로 결합 |
| `bm25_fallback` | 하이브리드 검색 중 임베딩 또는 벡터 검색 오류가 발생해 BM25로 응답 |

`results`에는 기사 ID, 제목, 링크, 발행 시각이 들어 있습니다. 발행 시각은 서울 시간입니다. `mode` 요청 기본값은 `HYBRID`이며, 페이지는 0부터 시작합니다. 페이지 크기는 1~10건이고 상위 100건까지 조회할 수 있습니다.

### 정확한 모델명으로 필터링

```bash
curl -fsS http://127.0.0.1:18081/api/news/search \
  -H 'Content-Type: application/json' \
  -d '{"text":"삼성전자 메모리","requiredTerms":["HBM4"]}'
```

`requiredTerms`는 모두 충족해야 합니다. 예제에서 `HBM4`는 별도 토큰으로 대조하므로 `HBM4E`와 구분됩니다. 최근 7일이 지난 샘플 기사도 검색 결과에서 제외합니다.

## 색인과 장애 전환

1. MySQL의 [샘플 기사](demo/seed.sql)를 읽어 제목과 요약을 Nori 색인에 먼저 등록합니다.
2. 별도 작업에서 BGE-M3로 벡터를 채웁니다. 키워드 색인이 끝나면 BM25를 사용할 수 있고, 문장형 검색에 벡터까지 반영되는 시점은 모델과 색인 준비 상태에 따라 달라집니다.
3. 검색 엔진의 순위를 유지하면서 MySQL에서 기사를 다시 조회합니다. 만료되거나 삭제된 원본은 응답에서 제외합니다.

Python 3으로 비교와 장애 전환을 확인할 수 있습니다. 마지막 명령은 이 Compose 환경의 임베딩 컨테이너를 잠시 중단하고 다시 시작합니다.

```bash
python3 scripts/smoke.py
python3 scripts/smoke.py --check-fallback
```

검증은 샘플의 한글 제목이 응답에서 유지되는지 확인한 뒤 같은 문장을 두 방식으로 검색합니다. RRF 결합 전 벡터 후보 점수도 출력합니다. 예제의 벡터 점수 하한은 `0.75`이며, `NEWS_SEARCH_MIN_VECTOR_SCORE`로 바꿔 결과 차이를 확인할 수 있습니다.

장애 전환 검증에서는 BGE-M3를 중단하고 `bm25_fallback` 응답, BM25와 동일한 결과, 전환 지표 증가, 모델 재시작 후 하이브리드 복구를 확인합니다. API 포트를 바꿨다면 스크립트에 `--url http://127.0.0.1:새포트`를 넘깁니다.

```bash
curl -fsS 'http://127.0.0.1:18081/actuator/metrics/news.search.responses?tag=mode:bm25_fallback'
```

처리 방식별 지표는 해당 방식의 응답이 처음 나간 뒤 표시됩니다. 모델 없이 BM25만 실습할 수도 있습니다.

```bash
NEWS_SEARCH_VECTOR_ENABLED=false docker compose up -d --build --wait mysql opensearch search-api
```

## 개발과 종료

```bash
./gradlew build
docker compose down
```

[GitHub Actions](.github/workflows/verify.yml)는 실제 MySQL, OpenSearch/Nori, BGE-M3로 비교와 장애 복구를 검증합니다. 샘플의 발행 시각은 DB 초기화 시 정하므로, 7일이 지나 새 샘플이 필요할 때는 `docker compose down --volumes`로 이 예제의 DB·색인·모델 캐시를 삭제한 뒤 다시 실행합니다.

예제 코드는 [MIT 라이선스](LICENSE)를 사용합니다. [BGE-M3 모델](https://huggingface.co/BAAI/bge-m3)은 실행 시 원본 배포처에서 받습니다.
