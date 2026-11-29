-- =====================================================
-- Reset demo account passwords
-- All five demo accounts (EMP001-EMP005) use the password: Demo@1234
-- =====================================================

UPDATE employee_credentials
SET password_hash = '$2b$12$POL.c1yWe/Sf3EQWPkdBWeHneAvMp4QgGZBKN77psGwXJ3fQtxsGS',
    updated_at = now()
WHERE employee_ref_id IN (
    SELECT id FROM employees
    WHERE employee_id IN ('EMP001', 'EMP002', 'EMP003', 'EMP004', 'EMP005')
);
