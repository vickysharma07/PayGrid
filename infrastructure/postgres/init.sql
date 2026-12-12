-- Separate logical databases and credentials: no service can write another's data.
CREATE USER bank_user PASSWORD 'bank_sandbox_pw';
CREATE USER paygrid_user PASSWORD 'paygrid_sandbox_pw';
CREATE USER store_user PASSWORD 'store_sandbox_pw';
CREATE DATABASE bank_db OWNER bank_user;
CREATE DATABASE paygrid_db OWNER paygrid_user;
CREATE DATABASE store_db OWNER store_user;
REVOKE CONNECT ON DATABASE bank_db, paygrid_db, store_db FROM PUBLIC;
