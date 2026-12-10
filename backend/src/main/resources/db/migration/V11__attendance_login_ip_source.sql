-- Earlier sessions retain their recorded IP. Their resolution method is unknown.
alter table attendance_sessions add column login_ip_source varchar(24);
