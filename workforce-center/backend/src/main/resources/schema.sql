create table if not exists projects(id bigserial primary key,name text unique not null);
create table if not exists employees(id text primary key,name text not null,email text unique not null,active boolean not null default true);
create table if not exists allocations(project_id bigint references projects,employee_id text references employees,primary key(project_id,employee_id));
create table if not exists shifts(code text primary key,start_time time,end_time time);
insert into shifts values ('M','06:00','15:00'),('G','09:00','18:00'),('E','14:00','23:00'),('N','22:00','07:00'),('WO',null,null),('PL',null,null) on conflict do nothing;
create table if not exists rosters(id bigserial primary key,project_id bigint references projects,period text not null,status text not null default 'DRAFT',created_at timestamptz default now());
create table if not exists entries(id bigserial primary key,roster_id bigint references rosters,employee_id text not null,day date not null,shift text not null);
create table if not exists attendance(employee_id text references employees,day date,check_in timestamp,check_out timestamp,primary key(employee_id,day));
create table if not exists audit(id bigserial primary key,action text,detail text,created_at timestamptz default now());
