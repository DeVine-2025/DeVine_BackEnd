ALTER TABLE member_report_credit RENAME COLUMN remaining_count TO paid_count;
ALTER TABLE member_report_credit ADD COLUMN free_count INTEGER NOT NULL DEFAULT 0;

WITH purchased AS (
    SELECT pay.member_id, SUM(pt.quantity * pt.unit_credit_amount) AS credits
    FROM payment pay
    JOIN payment_ticket pt ON pt.payment_id = pay.payment_id
    WHERE pay.amount > 0
      AND EXISTS (SELECT 1 FROM transaction t
                  WHERE t.payment_id = pay.payment_id AND t.type = 'PAYMENT' AND t.status = 'PAID')
      AND NOT EXISTS (SELECT 1 FROM transaction t
                      WHERE t.payment_id = pay.payment_id AND t.type = 'REFUND' AND t.status = 'REFUNDED')
    GROUP BY pay.member_id
)
UPDATE member_report_credit c
SET paid_count = LEAST(c.paid_count, COALESCE(p.credits, 0)),
    free_count = c.paid_count - LEAST(c.paid_count, COALESCE(p.credits, 0))
FROM member_report_credit c2
LEFT JOIN purchased p ON p.member_id = c2.member_id
WHERE c2.member_report_credit_id = c.member_report_credit_id;

ALTER TABLE dev_report ADD COLUMN credit_source VARCHAR(10);
