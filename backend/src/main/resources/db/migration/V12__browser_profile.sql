-- Historical sessions predate browser recognition and keep a null profile ID.
alter table user_sessions add column browser_profile_id varchar(20);
alter table attendance_sessions add column browser_profile_id varchar(20);
