-- =====================================================
-- 2027 Leave Balances
-- Same entitlements as 2026, so the demo keeps working after 1 January 2027.
-- =====================================================

INSERT INTO leave_balances (employee_ref_id, leave_type, balance_year, entitled_days)
SELECT id, 'ANNUAL', 2027, 18 FROM employees
ON CONFLICT (employee_ref_id, leave_type, balance_year) DO NOTHING;

INSERT INTO leave_balances (employee_ref_id, leave_type, balance_year, entitled_days)
SELECT id, 'CASUAL', 2027, 6 FROM employees
ON CONFLICT (employee_ref_id, leave_type, balance_year) DO NOTHING;

INSERT INTO leave_balances (employee_ref_id, leave_type, balance_year, entitled_days)
SELECT id, 'SICK', 2027, 10 FROM employees
ON CONFLICT (employee_ref_id, leave_type, balance_year) DO NOTHING;

-- =====================================================
-- 2027 Company Holidays
-- =====================================================

INSERT INTO company_holidays (holiday_date, name)
VALUES
    ('2027-01-01', 'New Year'),
    ('2027-01-26', 'Republic Day'),
    ('2027-08-15', 'Independence Day'),
    ('2027-10-02', 'Gandhi Jayanti'),
    ('2027-12-25', 'Christmas Day')
ON CONFLICT (holiday_date) DO NOTHING;
