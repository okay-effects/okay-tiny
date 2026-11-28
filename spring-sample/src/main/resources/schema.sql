create table accounts (name varchar(40) primary key, balance bigint not null);
create table account_tags (account varchar(40) not null, tag varchar(40) not null);
