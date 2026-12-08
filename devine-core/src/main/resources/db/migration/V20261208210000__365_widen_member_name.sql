-- member.name은 가입 시 Clerk 토큰의 name 클레임이 그대로 들어오므로 10자로는 부족하다.
ALTER TABLE member ALTER COLUMN name TYPE VARCHAR(100);
