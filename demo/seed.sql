SET NAMES utf8mb4;
USE example_news;

CREATE TABLE NEWS (
    id BIGINT PRIMARY KEY,
    title VARCHAR(255) NOT NULL,
    content TEXT NOT NULL,
    link VARCHAR(512) NOT NULL,
    pubDate DATETIME(6) NOT NULL,
    KEY news_publication (pubDate, id)
) CHARACTER SET utf8mb4;

-- All articles are synthetic. Publication times match the application's Seoul local clock.
SET @now = TIMESTAMPADD(HOUR, 9, UTC_TIMESTAMP(6));

INSERT INTO NEWS (id, title, content, link, pubDate) VALUES
  (1, '미 정부, 대중 첨단 반도체 수출 통제 강화',
   '상무부가 중국향 고성능 인공지능 반도체 수출 허가 요건을 강화했다.',
   'https://example.org/news/1', @now - INTERVAL 2 HOUR),
  (2, '삼성전자, HBM4 메모리 양산 일정 공개',
   '삼성전자가 차세대 HBM4를 하반기에 양산한다는 가상의 소식이다.',
   'https://example.org/news/2', @now - INTERVAL 3 HOUR),
  (3, '삼성전자, HBM4E 시제품 검증 시작',
   '차세대 메모리 HBM4E의 시제품 양산과 평가 일정에 관한 예시다.',
   'https://example.org/news/3', @now - INTERVAL 4 HOUR),
  (4, '한국은행, 기준금리 동결',
   '금융통화위원회가 물가 전망과 다음 회의 일정을 공개했다.',
   'https://example.org/news/4', @now - INTERVAL 6 HOUR),
  (5, '해솔군, 농어촌 주민 기본소득 시범사업 추진',
   '가상의 해솔군이 지역화폐로 월별 생활 지원금을 지급하는 사업을 준비한다.',
   'https://example.org/news/5', @now - INTERVAL 8 HOUR),
  (6, '해솔군, 농번기 교통편 확대',
   '가상의 해솔군이 농촌 마을을 연결하는 순환버스 운행을 늘린다.',
   'https://example.org/news/6', @now - INTERVAL 10 HOUR),
  (7, '바다시, 전기버스 충전소 확충',
   '시내버스 차고지에 다섯 곳의 전기차 충전 구역을 설치한다.',
   'https://example.org/news/7', @now - INTERVAL 12 HOUR),
  (8, '국내 반도체 기업, 장비 수출 증가',
   '검사 장비와 공정용 소재의 출하량이 지난달보다 늘었다는 가상의 통계다.',
   'https://example.org/news/8', @now - INTERVAL 1 DAY),
  (9, '도서관, 청소년 코딩 수업 개설',
   '공공도서관이 방과 후 파이썬 입문 수업에 참여할 학생을 모집한다.',
   'https://example.org/news/9', @now - INTERVAL 2 DAY),
  (10, '해안 도시, 침수 예방 배수로 정비',
   '장마를 앞두고 지하차도와 전통시장 주변 배수로를 점검했다.',
   'https://example.org/news/10', @now - INTERVAL 3 DAY),
  (99, '지난주보다 오래된 HBM4 메모리 기사',
   '검색의 최근 기사 범위를 확인하기 위한 가상 기사다.',
   'https://example.org/news/99', @now - INTERVAL 8 DAY);

CREATE USER 'search_reader'@'%' IDENTIFIED BY 'demo-search-reader';
GRANT SELECT ON example_news.NEWS TO 'search_reader'@'%';
