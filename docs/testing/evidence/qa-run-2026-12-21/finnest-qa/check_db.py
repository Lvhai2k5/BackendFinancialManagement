import json
import subprocess
import time
from pathlib import Path

OUT = Path(__file__).parent
PSQL = r"C:/Program Files/PostgreSQL/18/bin/psql.exe"
results = {}
label = f"QA DB {time.time_ns()}"
fixture = f"finnest-{time.time_ns()}@example.test"


def query(sql, code=0, sqlstate=None):
    result = subprocess.run(
        [PSQL, "-h", "127.0.0.1", "-p", "55437", "-U", "finnestqa",
         "-d", "postgres", "-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1",
         "-v", "VERBOSITY=verbose", "-c", sql],
        capture_output=True, encoding="utf-8", errors="replace", check=False, timeout=8,
    )
    assert result.returncode == code, f"psql trả exit {result.returncode}, cần {code}"
    assert not sqlstate or sqlstate in result.stderr, f"Không thấy SQLSTATE {sqlstate}"
    return result.stdout.strip()


def case(ids, work, detail):
    try:
        assert work(), "Dữ liệu đọc lại không khớp oracle"
        status = "PASS"
    except AssertionError as error:
        status, detail = "FAIL", str(error) + ". " + detail
    for key in ids.split():
        results[key] = [status, "PostgreSQL QA 18, cổng 55437. " + detail]


person = query(f"""insert into "Person" (name,email) values ('{label}','{fixture}') returning "personId" """)
family = query(f"""insert into "Family" (name) values ('{label}') returning "familyId" """)
columns = '("familyId","personId","familyMemberRole")'


def insert_member(family_id, person_id):
    return f"""insert into "Membership" {columns} values ({family_id},{person_id},'MEMBER')"""


def link():
    mid = query(insert_member(family, person) + ' returning "membershipId"')
    query(f"""insert into "Membership_permissions" ("membershipId",permission) values ({mid},'READ')""")
    return query(f"""select f."familyId", m."personId", mp.permission from "Family" f
        join "Membership" m on m."familyId"=f."familyId"
        join "Membership_permissions" mp using ("membershipId") where m."membershipId"={mid}""") == f"{family}|{person}|READ"


case("DB_INTEGRATION_003 DB_INTEGRATION_011", link, "Ghi và đọc lại liên kết Family → Membership → Membership_permissions.")


def nonexistent_foreign_key():
    query(insert_member(90000000000, person), code=1, sqlstate="23503")
    return query(f"""select count(*) from "Membership" where "familyId"=90000000000 and "personId"={person}""") == "0"


case("DB_INTEGRATION_004", nonexistent_foreign_key, "Family ID không tồn tại bị từ chối với SQLSTATE 23503; không có orphan.")


def duplicate():
    query(insert_member(family, person), code=1, sqlstate="23505")
    return query(f"""select count(*) from "Membership" where "familyId"={family} and "personId"={person}""") == "1"


case("DB_INTEGRATION_005", duplicate, "Membership trùng cặp family/person bị từ chối với SQLSTATE 23505.")


def referenced_delete():
    query(f"""delete from "Family" where "familyId"={family}""", code=1, sqlstate="23503")
    return query(f"""select count(*) from "Membership" where "familyId"={family}""") == "1"


case("DB_INTEGRATION_007", referenced_delete,
     "Xóa trực tiếp Family có Membership bị constraint chặn với SQLSTATE 23503, liên kết được giữ.")


def rollback():
    query(f"""begin; insert into "Family" (name) values ('{label} rollback');
            {insert_member(90000000000, person)}; commit;""", code=1, sqlstate="23503")
    return query(f"""select count(*) from "Family" where name='{label} rollback'""") == "0"


case("DB_INTEGRATION_002", rollback, "Transaction ghi Family rồi lỗi FK; phiên khác xác nhận không còn bản ghi dở dang.")
if results["DB_INTEGRATION_002"][0] == "PASS":
    results["DB_INTEGRATION_002"][0] = "PARTIAL"
    results["DB_INTEGRATION_002"][1] += " Đã xác nhận rollback ở DB. Còn cần gây lỗi qua service."

(OUT / "db-results.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
