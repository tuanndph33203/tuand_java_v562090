"""Verify on an ISOLATED MySQL test instance, never the application's database.

python docs/database/verify-mysql.py --mysql-bin <mysql.exe> --port 33379
Creates a uniquely named schema. Does not drop/alter any existing database.
"""
import argparse
import concurrent.futures
import datetime
import json
from pathlib import Path
import subprocess
import time
import uuid

p = argparse.ArgumentParser()
p.add_argument('--mysql-bin', required=True)
p.add_argument('--port', type=int, required=True)
a = p.parse_args()
if a.port == 3306:
    raise SystemExit('Use a separate test MySQL port, not the default application port.')
root = Path(__file__).resolve().parent
schema = 'hotel_design_test_' + uuid.uuid4().hex[:12]
client = [a.mysql_bin, '--no-defaults', '--host=127.0.0.1', f'--port={a.port}',
          '--user=root', '--default-character-set=utf8mb4', '--batch', '--skip-column-names']


def run(sql, database=True):
    return subprocess.run(client + ([schema] if database else []), input=sql,
                          capture_output=True, text=True, encoding='utf8', timeout=45)


def ok(sql):
    r = run(sql)
    if r.returncode:
        raise AssertionError(r.stderr)
    return r.stdout.strip()


passed = []


def reject(name, sql, error_code):
    r = run(sql)
    assert r.returncode != 0 and f'ERROR {error_code} ' in r.stderr, (name, r.stdout, r.stderr)
    passed.append(name)


ddl = f'CREATE DATABASE `{schema}` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; USE `{schema}`;\n'
ddl += (root / 'hotel-management.mysql.sql').read_text(encoding='utf8')
imported = run(ddl, database=False)
assert imported.returncode == 0, imported.stderr
assert ok('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE();') == '59'
passed.append('all_59_tables_created_with_foreign_keys_and_checks')

ok("""
INSERT INTO users (id, full_name, email, password_hash, status) VALUES
 (1,'Test Admin','admin@test.invalid','HASH_ONLY_TEST','ACTIVE'),
 (2,'Test Customer','customer@test.invalid','HASH_ONLY_TEST','ACTIVE'),
 (3,'Other Customer','other@test.invalid','HASH_ONLY_TEST','ACTIVE');
INSERT INTO customers (id,user_id,customer_code,full_name) VALUES
 (1,2,'C001','Test Customer'),(2,3,'C002','Other Customer');
INSERT INTO floors (id,code,name,area_name,floor_number) VALUES (1,'F1','Floor 1','A',1);
INSERT INTO room_types (id,code,name,base_price,max_adults,max_children,max_occupancy)
 VALUES (1,'STD','Standard',800000,2,1,3);
INSERT INTO rooms (id,room_number,room_type_id,floor_id,sell_from) VALUES (1,'101',1,1,'2026-11-01');
INSERT INTO deposit_policies (id,code,name,amount_type,amount_value) VALUES (1,'DEP','Deposit','PERCENT',30);
INSERT INTO cancellation_policies (id,code,name) VALUES (1,'CAN','Cancellation');
INSERT INTO bookings (id,booking_code,customer_id,source,contact_name,contact_phone,deposit_policy_id,cancellation_policy_id,policy_snapshot)
 VALUES (1,'BK1',1,'ONLINE','Test','000',1,1,'{}'),(2,'BK2',2,'ONLINE','Other','001',1,1,'{}');
INSERT INTO booking_rooms (id,booking_id,line_number,room_type_id,room_type_name_snapshot,
 check_in_date,check_out_date,expected_check_in_at,expected_check_out_at,adults)
 VALUES (1,1,1,1,'Standard','2026-11-03','2026-11-04','2026-11-03 07:00:00','2026-11-04 05:00:00',1),
        (2,2,1,1,'Standard','2026-11-03','2026-11-04','2026-11-03 07:00:00','2026-11-04 05:00:00',1);
INSERT INTO room_type_inventory (room_type_id,stay_date,total_rooms,sellable_rooms) VALUES (1,'2026-11-03',1,1);
INSERT INTO booking_room_nights (id,booking_room_id,stay_date,inventory_room_type_id,
 base_price_snapshot,nightly_rate,net_room_amount) VALUES (1,1,'2026-11-03',1,800000,800000,800000);
INSERT INTO room_allocations (id,booking_room_id,room_id,from_date,to_date)
 VALUES (1,1,1,'2026-11-03','2026-11-04'), (2,2,1,'2026-11-03','2026-11-04');
INSERT INTO room_blocks (id,room_id,block_type,from_date,to_date,reason,created_by)
 VALUES (1,1,'MAINTENANCE','2026-11-03','2026-11-04','TEST CONFLICT',1);
INSERT INTO room_night_claims (room_id,stay_date,room_allocation_id) VALUES (1,'2026-11-03',1);
""")
reject('overlapping_room_booking_rejected_by_primary_key',
       "INSERT INTO room_night_claims (room_id,stay_date,room_allocation_id) VALUES (1,'2026-11-03',2);", 1062)
reject('maintenance_conflicting_with_booking_rejected',
       "INSERT INTO room_night_claims (room_id,stay_date,room_block_id) VALUES (1,'2026-11-03',1);", 1062)
reject('claim_cannot_have_booking_and_block_owners',
       "INSERT INTO room_night_claims (room_id,stay_date,room_allocation_id,room_block_id) VALUES (1,'2026-11-04',1,1);", 3819)
reject('zero_night_booking_rejected',
       "UPDATE booking_rooms SET check_out_date=check_in_date WHERE id=1;", 3819)
reject('inconsistent_nightly_discount_rejected',
       'UPDATE booking_room_nights SET voucher_discount_amount=900000 WHERE id=1;', 3819)
reject('refund_without_original_payment_rejected', """
INSERT INTO payment_transactions (transaction_code,booking_id,kind,method,provider,idempotency_key,amount)
VALUES ('BAD',1,'REFUND','CASH','CASH','BAD',100);""", 3819)
reject('review_cannot_claim_another_customers_booking',
       'INSERT INTO reviews (booking_id,booking_room_id,customer_id,rating) VALUES (1,1,2,5);', 1452)
reject('out_of_range_review_rejected',
       'INSERT INTO reviews (booking_id,booking_room_id,customer_id,rating) VALUES (1,1,1,6);', 3819)

# Two simultaneous transactions compete for the last remaining room type/night.
# The conditional UPDATE rechecks current values after taking the InnoDB row lock.
lock_sql = """START TRANSACTION;
UPDATE room_type_inventory SET held_rooms=held_rooms+1
WHERE room_type_id=1 AND stay_date='2026-11-03' AND held_rooms+reserved_rooms<sellable_rooms;
SELECT ROW_COUNT();
DO SLEEP(1);
COMMIT;"""
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    first = pool.submit(ok, lock_sql)
    time.sleep(0.15)
    second = pool.submit(ok, lock_sql.replace('DO SLEEP(1);', ''))
    outcomes = sorted([first.result(), second.result()])
assert outcomes == ['0', '1'], outcomes
assert ok("SELECT held_rooms FROM room_type_inventory WHERE room_type_id=1 AND stay_date='2026-11-03';") == '1'
passed.append('two_concurrent_holds_only_one_wins_last_room')
reject('inventory_capacity_check_blocks_overselling_even_without_conditional_update',
       "UPDATE room_type_inventory SET held_rooms=held_rooms+1 WHERE room_type_id=1 AND stay_date='2026-11-03';", 3819)

ok("""
INSERT INTO booking_charges (id,booking_id,booking_room_id,booking_room_night_id,source_key,kind,description,service_date,unit_price,amount)
 VALUES (1,1,1,1,'ROOM:1','ROOM','Room','2026-11-03',800000,800000);
INSERT INTO booking_charges (id,booking_id,booking_room_id,booking_room_night_id,source_key,kind,description,service_date,unit_price,amount)
 VALUES (2,1,1,1,'TAX:1','TAX','Tax','2026-11-03',80000,80000);
INSERT INTO payment_transactions (id,transaction_code,booking_id,kind,method,provider,idempotency_key,amount,status,paid_at)
 VALUES (1,'P1',1,'DEPOSIT','CASH','CASH','P1',300000,'SUCCEEDED','2026-11-03 07:00:00'),
        (2,'P2',1,'PAYMENT','CASH','CASH','P2',580000,'SUCCEEDED','2026-11-03 08:00:00');
INSERT INTO payment_transactions (id,transaction_code,booking_id,parent_payment_id,kind,method,provider,idempotency_key,amount,status,paid_at)
 VALUES (3,'R1',1,1,'REFUND','CASH','CASH','R1',100000,'SUCCEEDED','2026-11-03 09:00:00');
""")
reject('duplicate_payment_retry_key_rejected', """
INSERT INTO payment_transactions (transaction_code,booking_id,kind,method,provider,idempotency_key,amount)
VALUES ('P3',1,'PAYMENT','CASH','CASH','P1',100);""", 1062)
reject('charge_cannot_point_to_a_room_from_another_booking', """
INSERT INTO booking_charges (booking_id,booking_room_id,source_key,kind,description,service_date,unit_price,amount)
VALUES (2,1,'BAD','ADJUSTMENT','Bad owner','2026-11-03',100,100);""", 1452)
balance = ok("""
SELECT (SELECT SUM(amount) FROM booking_charges WHERE booking_id=1 AND status='POSTED') -
       (SELECT SUM(CASE WHEN kind='REFUND' THEN -amount ELSE amount END)
        FROM payment_transactions WHERE booking_id=1 AND status='SUCCEEDED');
""")
assert balance == '100000.00', balance
passed.append('deposit_multiple_payments_and_partial_refund_balance_is_correct')

reports = run((root / 'reports.mysql.sql').read_text(encoding='utf8'))
assert reports.returncode == 0, reports.stderr
passed.append('all_12_report_queries_execute_without_sql_errors')

result = {
    'mysql_version': ok('SELECT VERSION();'),
    'test_environment': 'isolated localhost test instance; application database untouched',
    'schema': schema,
    'tables': int(ok('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE();')),
    'foreign_keys': int(ok("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_type='FOREIGN KEY';")),
    'check_constraints': int(ok("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_type='CHECK';")),
    'passed_count': len(passed),
    'passed': passed,
    'scope': 'DDL, key constraints, one inventory concurrency scenario, balance arithmetic and query execution. Not a complete application integration test.',
}
(root / 'mysql-verification.json').write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n', encoding='utf8')
print(json.dumps(result, indent=2, ensure_ascii=False))
