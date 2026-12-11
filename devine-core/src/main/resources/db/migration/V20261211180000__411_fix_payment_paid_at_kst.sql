UPDATE transaction
SET paid_at = paid_at + INTERVAL '9 hours'
WHERE type = 'PAYMENT'
  AND paid_at IS NOT NULL;
