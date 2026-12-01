-- 프로젝트 한 줄 소개. 기존 프로젝트는 NULL
-- 컬럼은 넉넉히 두고 최대 길이(100자)는 요청 검증에서 제한한다
ALTER TABLE project ADD COLUMN summary VARCHAR(255);
