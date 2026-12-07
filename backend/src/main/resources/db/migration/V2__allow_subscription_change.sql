-- 구독 상태를 바꾸면 한 방문자 안에 같은 등급×상태의 계정이 둘이 될 수 있다.
alter table fixture_account drop constraint fixture_account_owner_id_plan_status_key;
