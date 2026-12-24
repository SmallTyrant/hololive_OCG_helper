import sqlite3
import re
from pathlib import Path

from app.constants import TAG_ALIAS

_COL_CACHE: dict[int, dict[str, set[str]]] = {}
_JOIN_CACHE: dict[int, str | None] = {}
_MISSING = object()
_TOKEN_SPLIT_RE = re.compile(r"[\s,|/]+")
RARITY_ORDER = (
    "C",
    "U",
    "R",
    "RR",
    "SR",
    "S",
    "RE",
    "RRR",
    "OSR",
    "OUR",
    "UR",
    "SEC",
    "SY",
    "OC",
    "HR",
    "P",
)
RARITY_ORDER_INDEX = {rarity: index for index, rarity in enumerate(RARITY_ORDER)}


def ensure_db(path: str) -> bool:
    if not path or not path.strip():
        return False
    p = Path(path)
    if p.exists():
        return False
    p.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(path)
    try:
        from app.services.schema import init_db
        init_db(conn)
    finally:
        conn.close()
    return True


def open_db(path: str) -> sqlite3.Connection:
    if not path or not path.strip():
        raise ValueError("DB path is empty")
    ensure_db(path)
    conn = sqlite3.connect(path, factory=CachedConnection)
    conn.row_factory = sqlite3.Row
    return conn


def _conn_key(conn: sqlite3.Connection) -> int:
    return id(conn)


def clear_conn_cache(conn: sqlite3.Connection) -> None:
    key = _conn_key(conn)
    _COL_CACHE.pop(key, None)
    _JOIN_CACHE.pop(key, None)


class CachedConnection(sqlite3.Connection):
    def close(self) -> None:
        clear_conn_cache(self)
        super().close()

def _normalize_term(text: str) -> str:
    out = (text or "").strip().lower()
    for ch in (" ", "\t", "\n", "\r", "#", "_", "-", "/", "|", ",", "."):
        out = out.replace(ch, "")
    return out


def _unique_terms(values: list[str]) -> list[str]:
    out: list[str] = []
    seen: set[str] = set()
    for value in values:
        v = (value or "").strip()
        if not v or v in seen:
            continue
        seen.add(v)
        out.append(v)
    return out


def _is_related_term(a: str, b: str) -> bool:
    na = _normalize_term(a)
    nb = _normalize_term(b)
    if not na or not nb:
        return False
    if na == nb:
        return True
    if len(na) < 2 or len(nb) < 2:
        return False
    return na in nb or nb in na


def _build_search_terms(q: str) -> list[str]:
    split_terms = [
        term
        for term in _TOKEN_SPLIT_RE.split(q)
        if len(_normalize_term(term)) >= 3
    ]
    base_terms = _unique_terms([q, *split_terms])
    expanded = list(base_terms)

    for term in base_terms:
        for key, values in TAG_ALIAS.items():
            alias_terms = [key, *values]
            if any(_is_related_term(term, alias) for alias in alias_terms):
                expanded.extend(alias_terms)

    return _unique_terms(expanded)


def _sql_normalize_expr(column: str) -> str:
    return (
        f"REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(LOWER(COALESCE({column},'')),"
        " ' ', ''), '#', ''), '_', ''), '-', ''), '/', ''), ',', '')"
    )


def rarity_sort_key(rarity: str) -> tuple[int, str]:
    normalized = (rarity or "").strip().upper()
    return (RARITY_ORDER_INDEX.get(normalized, len(RARITY_ORDER_INDEX)), normalized)


def _cols(conn: sqlite3.Connection, table: str) -> set[str]:
    key = _conn_key(conn)
    table_cache = _COL_CACHE.get(key)
    if table_cache is not None and table in table_cache:
        return table_cache[table]
    rows = conn.execute(f"PRAGMA table_info({table})").fetchall()
    cols = {r[1] for r in rows}  # r[1] = column name
    if table_cache is None:
        table_cache = {}
        _COL_CACHE[key] = table_cache
    table_cache[table] = cols
    return cols

def _build_tag_joins(conn: sqlite3.Connection) -> str | None:
    """
    DB마다 스키마가 달라서 print_tags/tags 컬럼을 보고 JOIN을 결정.
    지원 케이스:
      1) print_tags(print_id, tag) + tags(tag, normalized)
      2) print_tags(print_id, tag_id) + tags(tag_id, tag, normalized)
    """
    key = _conn_key(conn)
    cached = _JOIN_CACHE.get(key, _MISSING)
    if cached is not _MISSING:
        return cached

    pt_cols = _cols(conn, "print_tags")
    t_cols = _cols(conn, "tags")

    # Case 1
    if "tag" in pt_cols and "tag" in t_cols:
        joins = """
        LEFT JOIN print_tags pt ON pt.print_id = p.print_id
        LEFT JOIN tags t ON t.tag = pt.tag
        """
        _JOIN_CACHE[key] = joins
        return joins

    # Case 2
    if "tag_id" in pt_cols and "tag_id" in t_cols:
        joins = """
        LEFT JOIN print_tags pt ON pt.print_id = p.print_id
        LEFT JOIN tags t ON t.tag_id = pt.tag_id
        """
        _JOIN_CACHE[key] = joins
        return joins

    # Fallback: tags JOIN 불가 → 태그 검색 없이 카드번호/이름만
    _JOIN_CACHE[key] = None
    return None

_EXACT_YELL_ALIASES: dict[str, list[str]] = {
    "엘": ["옐", "エール", "yell"],
    "옐": ["엘", "エール", "yell"],
    "エール": ["옐", "엘", "yell"],
    "yell": ["옐", "엘", "エール"],
}
_YELL_COLORS_KO = ("백", "적", "청", "녹", "자", "황")
_WORD_BOUNDARY_SEPARATORS = (
    "・", "!", "！", "?", "？", "♪", "「", "」", "『", "』",
    "(", ")", "[", "]", ",", ".", "/", "-", "_",
)


def _escape_like(value: str) -> str:
    return (value or "").replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


def _normalize_word_search_term(text: str) -> str:
    out = (text or "").strip().lower()
    for ch in ("\t", "\n", "\r", *_WORD_BOUNDARY_SEPARATORS):
        out = out.replace(ch, " ")
    return " ".join(out.split())


def _sql_word_boundary_expr(column: str) -> str:
    expr = f"LOWER(COALESCE({column},''))"
    for fn in ("char(9)", "char(10)", "char(13)"):
        expr = f"REPLACE({expr}, {fn}, ' ')"
    for ch in _WORD_BOUNDARY_SEPARATORS:
        expr = f"REPLACE({expr}, '{ch}', ' ')"
    expr = f"REPLACE(REPLACE(REPLACE(TRIM({expr}), '  ', ' '), '  ', ' '), '  ', ' ')"
    return f"(' ' || {expr} || ' ')"


def _build_exact_search_terms(q: str) -> list[str]:
    trimmed = (q or "").strip()
    base_terms = _unique_terms([trimmed])
    expanded = list(base_terms)
    norm_q = _normalize_term(trimmed)
    if norm_q:
        for key, values in TAG_ALIAS.items():
            alias_terms = [key, *values]
            if any(_normalize_term(alias) == norm_q for alias in alias_terms):
                expanded.extend(alias_terms)
        for key, values in _EXACT_YELL_ALIASES.items():
            if _normalize_term(key) == norm_q:
                expanded.extend([key, *values])
        if len(norm_q) == 2 and norm_q[0] in _YELL_COLORS_KO and norm_q[1] in ("엘", "옐"):
            color = norm_q[0]
            expanded.extend([f"{color} 엘", f"{color} 옐", f"{color}엘", f"{color}옐"])
    if trimmed.endswith(" 엘"):
        prefix = trimmed[:-2].strip()
        if prefix:
            expanded.append(f"{prefix} 옐")
    elif trimmed.endswith(" 옐"):
        prefix = trimmed[:-2].strip()
        if prefix:
            expanded.append(f"{prefix} 엘")
    return _unique_terms(expanded)


def _has_tags_ko_join(conn: sqlite3.Connection) -> bool:
    if "tag_id" not in _cols(conn, "tags"):
        return False
    return (
        conn.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='tags_ko'"
        ).fetchone()
        is not None
    )


def query_suggest(conn: sqlite3.Connection, q: str, limit: int | None = None) -> list[dict]:
    q = (q or "").strip()
    if not q:
        return []

    like = f"%{q}%"
    terms = _build_search_terms(q)
    normalized_terms = _unique_terms([_normalize_term(term) for term in terms])

    joins = _build_tag_joins(conn)

    # 태그 JOIN 가능하면 tag(+tags_ko)까지 검색
    if joins:
        has_tags_ko = _has_tags_ko_join(conn)
        ko_tag_join = "LEFT JOIN tags_ko tk ON tk.tag_id = t.tag_id" if has_tags_ko else ""
        ko_tag_like = " OR (tk.tag IS NOT NULL AND (tk.tag LIKE ? OR COALESCE(tk.normalized,'') LIKE ?))" if has_tags_ko else ""
        sql = f"""
        SELECT DISTINCT
            p.print_id,
            p.card_number,
            COALESCE(p.name_ja,'') AS name_ja,
            COALESCE(ko.name,'') AS name_ko
        FROM prints p
        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
        LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id
        {joins}
        {ko_tag_join}
        WHERE
            UPPER(p.card_number) LIKE UPPER(?)
            OR COALESCE(p.name_ja,'') LIKE ?
            OR COALESCE(ko.name,'') LIKE ?
            OR COALESCE(ko.effect_text,'') LIKE ?
            OR COALESCE(ja.effect_text,'') LIKE ?
            OR (t.tag IS NOT NULL AND (t.tag LIKE ? OR COALESCE(t.normalized,'') LIKE ?))
            {ko_tag_like}
        """
        params = [like, like, like, like, like, like, like]
        if has_tags_ko:
            params += [like, like]

        for term in terms:
            sql += " OR t.tag LIKE ? OR COALESCE(t.normalized,'') LIKE ?"
            params += [f"%{term}%", f"%{term}%"]
            if has_tags_ko:
                sql += " OR tk.tag LIKE ? OR COALESCE(tk.normalized,'') LIKE ?"
                params += [f"%{term}%", f"%{term}%"]

        if normalized_terms:
            norm_card_number = _sql_normalize_expr("p.card_number")
            norm_tag = _sql_normalize_expr("t.tag")
            norm_normalized = _sql_normalize_expr("t.normalized")
            norm_tk_tag = _sql_normalize_expr("tk.tag") if has_tags_ko else ""
            norm_tk_normalized = _sql_normalize_expr("tk.normalized") if has_tags_ko else ""
            norm_name_ja = _sql_normalize_expr("p.name_ja")
            norm_name_ko = _sql_normalize_expr("ko.name")
            norm_effect_text = _sql_normalize_expr("ko.effect_text")
            norm_effect_text_ja = _sql_normalize_expr("ja.effect_text")
            for term in normalized_terms:
                if not term:
                    continue
                sql += (
                    f" OR {norm_card_number} LIKE ? OR {norm_tag} LIKE ? OR {norm_normalized} LIKE ?"
                    f" OR {norm_name_ja} LIKE ? OR {norm_name_ko} LIKE ? OR {norm_effect_text} LIKE ?"
                    f" OR {norm_effect_text_ja} LIKE ?"
                )
                params += [f"%{term}%", f"%{term}%", f"%{term}%", f"%{term}%", f"%{term}%", f"%{term}%", f"%{term}%"]
                if has_tags_ko:
                    sql += f" OR {norm_tk_tag} LIKE ? OR {norm_tk_normalized} LIKE ?"
                    params += [f"%{term}%", f"%{term}%"]

        sql += " ORDER BY p.card_number"
        if limit is not None and limit > 0:
            sql += " LIMIT ?"
            params.append(limit)

        return [dict(r) for r in conn.execute(sql, params)]

    # 태그 JOIN 불가하면 카드번호/이름만 검색
    sql = """
    SELECT
        p.print_id,
        p.card_number,
        COALESCE(p.name_ja,'') AS name_ja,
        COALESCE(ko.name,'') AS name_ko
    FROM prints p
    LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
    LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id
    WHERE UPPER(p.card_number) LIKE UPPER(?)
       OR COALESCE(p.name_ja,'') LIKE ?
       OR COALESCE(ko.name,'') LIKE ?
       OR COALESCE(ko.effect_text,'') LIKE ?
       OR COALESCE(ja.effect_text,'') LIKE ?
    """
    params: list[object] = [like, like, like, like, like]
    if normalized_terms:
        norm_card_number = _sql_normalize_expr("p.card_number")
        norm_name_ja = _sql_normalize_expr("p.name_ja")
        norm_name_ko = _sql_normalize_expr("ko.name")
        norm_effect_text = _sql_normalize_expr("ko.effect_text")
        norm_effect_text_ja = _sql_normalize_expr("ja.effect_text")
        for term in normalized_terms:
            if not term:
                continue
            sql += (
                f" OR {norm_card_number} LIKE ? OR {norm_name_ja} LIKE ? OR {norm_name_ko} LIKE ?"
                f" OR {norm_effect_text} LIKE ? OR {norm_effect_text_ja} LIKE ?"
            )
            params += [f"%{term}%", f"%{term}%", f"%{term}%", f"%{term}%", f"%{term}%"]
    sql += " ORDER BY p.card_number"
    if limit is not None and limit > 0:
        sql += " LIMIT ?"
        params.append(limit)
    return [dict(r) for r in conn.execute(sql, params)]


def query_exact(conn: sqlite3.Connection, q: str, limit: int | None = None) -> list[dict]:
    """
    정확 검색 모드:
    - 태그(tags/tags_ko tag/normalized 및 TAG_ALIAS 정확 별칭), 카드번호, 이름(일/한 전체 및 어절 정확 일치), 카드타입 정확 일치 반환
    - 효과문 전문 검색은 수행하지 않음
    """
    q = (q or "").strip()
    if not q:
        return []

    exact_terms = _build_exact_search_terms(q)
    normalized_terms = _unique_terms([_normalize_term(term) for term in exact_terms])
    word_terms = _unique_terms([_normalize_word_search_term(term) for term in exact_terms])
    has_card_type = "card_type" in _cols(conn, "prints")
    joins = _build_tag_joins(conn)
    if joins:
        has_tags_ko = _has_tags_ko_join(conn)
        ko_tag_join = "LEFT JOIN tags_ko tk ON tk.tag_id = t.tag_id" if has_tags_ko else ""
        sql = f"""
        SELECT DISTINCT
            p.print_id,
            p.card_number,
            COALESCE(p.name_ja,'') AS name_ja,
            COALESCE(ko.name,'') AS name_ko
        FROM prints p
        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
        {joins}
        {ko_tag_join}
        WHERE
            UPPER(COALESCE(p.card_number,'')) = UPPER(?)
            OR LOWER(COALESCE(p.name_ja,'')) = LOWER(?)
            OR LOWER(COALESCE(ko.name,'')) = LOWER(?)
        """
        params: list[object] = [q, q, q]

        for term in exact_terms:
            sql += " OR (t.tag IS NOT NULL AND (LOWER(COALESCE(t.tag,'')) = LOWER(?) OR LOWER(COALESCE(t.normalized,'')) = LOWER(?)))"
            params += [term, term]
            if has_tags_ko:
                sql += " OR (tk.tag IS NOT NULL AND (LOWER(COALESCE(tk.tag,'')) = LOWER(?) OR LOWER(COALESCE(tk.normalized,'')) = LOWER(?)))"
                params += [term, term]
            if has_card_type:
                sql += " OR LOWER(TRIM(COALESCE(p.card_type,''))) = LOWER(?)"
                params.append(term)

        if word_terms:
            word_name_ko = _sql_word_boundary_expr("ko.name")
            word_name_ja = _sql_word_boundary_expr("p.name_ja")
            for w_term in word_terms:
                pattern = f"% {_escape_like(w_term)} %"
                sql += f" OR {word_name_ko} LIKE ? ESCAPE '\\' OR {word_name_ja} LIKE ? ESCAPE '\\'"
                params += [pattern, pattern]

        if normalized_terms:
            norm_card_number = _sql_normalize_expr("p.card_number")
            norm_name_ja = _sql_normalize_expr("p.name_ja")
            norm_name_ko = _sql_normalize_expr("ko.name")
            norm_tag = _sql_normalize_expr("t.tag")
            norm_normalized = _sql_normalize_expr("t.normalized")
            norm_tk_tag = _sql_normalize_expr("tk.tag") if has_tags_ko else ""
            norm_tk_normalized = _sql_normalize_expr("tk.normalized") if has_tags_ko else ""
            for norm_term in normalized_terms:
                if not norm_term:
                    continue
                sql += (
                    f" OR {norm_card_number} = ? OR {norm_name_ja} = ? OR {norm_name_ko} = ?"
                    f" OR (t.tag IS NOT NULL AND ({norm_tag} = ? OR {norm_normalized} = ?))"
                )
                params += [norm_term, norm_term, norm_term, norm_term, norm_term]
                if has_tags_ko:
                    sql += f" OR (tk.tag IS NOT NULL AND ({norm_tk_tag} = ? OR {norm_tk_normalized} = ?))"
                    params += [norm_term, norm_term]

        sql += " ORDER BY p.card_number"
        if limit is not None and limit > 0:
            sql += " LIMIT ?"
            params.append(limit)

        return [dict(r) for r in conn.execute(sql, params)]

    # 태그 JOIN이 안 되는 스키마에서는 카드번호/이름 정확 검색만 수행
    sql = """
    SELECT
        p.print_id,
        p.card_number,
        COALESCE(p.name_ja,'') AS name_ja,
        COALESCE(ko.name,'') AS name_ko
    FROM prints p
    LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
    WHERE
        UPPER(COALESCE(p.card_number,'')) = UPPER(?)
        OR LOWER(COALESCE(p.name_ja,'')) = LOWER(?)
        OR LOWER(COALESCE(ko.name,'')) = LOWER(?)
    """
    params = [q, q, q]
    if has_card_type:
        for term in exact_terms:
            sql += " OR LOWER(TRIM(COALESCE(p.card_type,''))) = LOWER(?)"
            params.append(term)
    if word_terms:
        word_name_ko = _sql_word_boundary_expr("ko.name")
        word_name_ja = _sql_word_boundary_expr("p.name_ja")
        for w_term in word_terms:
            pattern = f"% {_escape_like(w_term)} %"
            sql += f" OR {word_name_ko} LIKE ? ESCAPE '\\' OR {word_name_ja} LIKE ? ESCAPE '\\'"
            params += [pattern, pattern]
    if normalized_terms:
        norm_card_number = _sql_normalize_expr("p.card_number")
        norm_name_ja = _sql_normalize_expr("p.name_ja")
        norm_name_ko = _sql_normalize_expr("ko.name")
        for norm_term in normalized_terms:
            if not norm_term:
                continue
            sql += f" OR {norm_card_number} = ? OR {norm_name_ja} = ? OR {norm_name_ko} = ?"
            params += [norm_term, norm_term, norm_term]
    sql += " ORDER BY p.card_number"
    if limit is not None and limit > 0:
        sql += " LIMIT ?"
        params.append(limit)
    return [dict(r) for r in conn.execute(sql, params)]


def list_cards(conn: sqlite3.Connection, limit: int = 120) -> list[dict]:
    row_limit = max(1, int(limit or 120))
    return [
        dict(r)
        for r in conn.execute(
            """
            SELECT
                p.print_id,
                p.card_number,
                COALESCE(p.name_ja,'') AS name_ja,
                COALESCE(ko.name,'') AS name_ko
            FROM prints p
            LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
            ORDER BY p.card_number
            LIMIT ?
            """,
            (row_limit,),
        )
    ]


def list_cards_for_deck(conn: sqlite3.Connection, limit: int = 5000, query: str = "") -> list[dict]:
    from app.services.decks import extract_card_type

    row_limit = max(1, int(limit or 5000))
    pattern = "%" + query.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
    has_illustrations = (
        conn.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='card_illustrations'"
        ).fetchone()
        is not None
    )
    illustrations_sql = (
        """COALESCE((
                SELECT GROUP_CONCAT(DISTINCT UPPER(COALESCE(ci.rarity, '')))
                FROM card_illustrations ci
                WHERE UPPER(ci.card_number) = UPPER(p.card_number)
            ), '') AS illustration_rarities"""
        if has_illustrations
        else "'' AS illustration_rarities"
    )
    rows = conn.execute(
        f"""
        SELECT
            p.print_id,
            p.card_number,
            COALESCE(p.name_ja,'') AS name_ja,
            COALESCE(ko.name,'') AS name_ko,
            COALESCE(p.image_url,'') AS image_url,
            COALESCE(p.card_type,'') AS card_type,
            COALESCE(p.color,'') AS color,
            COALESCE(p.rarity,'') AS rarity,
            COALESCE(ko.effect_text,'') AS ko_text,
            COALESCE(ja.effect_text,'') AS ja_text,
            {illustrations_sql}
        FROM prints p
        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
        LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id
        WHERE p.card_number LIKE ? ESCAPE '\\'
           OR p.name_ja LIKE ? ESCAPE '\\'
           OR ko.name LIKE ? ESCAPE '\\'
        ORDER BY p.card_number
        LIMIT ?
        """,
        (pattern, pattern, pattern, row_limit),
    ).fetchall()
    result: list[dict] = []
    for raw in rows:
        item = dict(raw)
        item["card_type"] = extract_card_type(item.get("card_type") or "", item.get("ja_text") or "")
        result.append(item)
    return result


def list_card_illustrations(
    conn: sqlite3.Connection,
    card_number: str,
    fallback_image_url: str = "",
) -> list[dict]:
    card_number = (card_number or "").strip()
    if not card_number:
        return []

    table_names = {row[0] for row in conn.execute("SELECT name FROM sqlite_master WHERE type='table' AND name='card_illustrations'")}
    if "card_illustrations" not in table_names:
        return [{"option_key": "default", "rarity": "", "image_url": fallback_image_url, "is_default": 1}] if fallback_image_url else []

    rows = conn.execute(
        """
        SELECT
            COALESCE(rarity, '') AS rarity,
            COALESCE(image_url, '') AS image_url,
            COALESCE(is_default, 0) AS is_default
        FROM card_illustrations
        WHERE UPPER(card_number) = UPPER(?)
        """,
        (card_number,),
    ).fetchall()

    options: list[dict] = []
    seen: set[tuple[str, str]] = set()
    fallback_image_url = (fallback_image_url or "").strip()
    fallback_bound = False

    for row in rows:
        rarity = (row["rarity"] or "").strip().upper()
        if rarity == "S":
            continue
        image_url = (row["image_url"] or "").strip()
        is_default = int(row["is_default"] or 0)
        if not image_url and fallback_image_url and (is_default or not fallback_bound):
            image_url = fallback_image_url
            fallback_bound = True
        if not rarity and not image_url:
            continue
        dedupe_key = (rarity, image_url)
        if dedupe_key in seen:
            continue
        seen.add(dedupe_key)
        options.append(
            {
                "option_key": f"{rarity or 'default'}::{image_url or 'none'}",
                "rarity": rarity,
                "image_url": image_url,
                "is_default": is_default,
            }
        )

    options.sort(key=lambda item: (rarity_sort_key(item.get("rarity") or ""), -(1 if item.get("is_default") else 0)))
    if not options and fallback_image_url:
        options.append({"option_key": "default", "rarity": "", "image_url": fallback_image_url, "is_default": 1})

    return options

def load_card_detail(conn: sqlite3.Connection, pid: int) -> dict | None:
    r = conn.execute(
        """
        SELECT
            ko.effect_text AS ko_text,
            ko.name AS ko_name,
            ja.effect_text AS ja_text,
            ja.name AS ja_name
        FROM prints p
        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
        LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id
        WHERE p.print_id=?
        """,
        (pid,),
    ).fetchone()
    if not r:
        return None
    detail = dict(r)

    # print_tags 테이블에서 태그를 가져와 ko_text에 없으면 추가
    tag_joins = _build_tag_joins(conn)
    if tag_joins:
        # tags_ko가 있고 tags에 tag_id가 있을 때만 한국어 태그 우선, 없으면 원본 사용
        has_tags_ko = (
            "tag_id" in _cols(conn, "tags")
            and "tags_ko" in {
                row[0]
                for row in conn.execute(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='tags_ko'"
                )
            }
        )
        tag_select = "COALESCE(ko.tag, t.tag, '')" if has_tags_ko else "COALESCE(t.tag,'')"
        ko_join = "LEFT JOIN tags_ko ko ON ko.tag_id = t.tag_id" if has_tags_ko else ""
        tag_rows = conn.execute(
            f"""
            SELECT {tag_select} AS tag
            FROM prints p
            {tag_joins}
            {ko_join}
            WHERE p.print_id=?
            ORDER BY t.tag
            """,
            (pid,),
        ).fetchall()
        tags = []
        seen: set[str] = set()
        for (tag,) in tag_rows:
            tag = (tag or "").strip()
            if not tag:
                continue
            if not tag.startswith("#"):
                tag = f"#{tag}"
            if tag not in seen:
                seen.add(tag)
                tags.append(tag)
        if tags:
            ko_text = (detail.get("ko_text") or "").strip()
            lines = [line.strip() for line in ko_text.splitlines() if line.strip()]
            has_standalone_tag_section = (
                "태그" in lines
                or any(line.startswith("#") and all(token.startswith("#") for token in line.split()) for line in lines)
            )
            if not has_standalone_tag_section:
                tag_line = " ".join(tags)
                detail["ko_text"] = f"{ko_text}\n태그\n{tag_line}" if ko_text else f"태그\n{tag_line}"

    return detail


def get_print_brief(conn: sqlite3.Connection, print_id: int) -> dict | None:
    row = conn.execute(
        """
        SELECT
            p.print_id,
            p.card_number,
            COALESCE(p.name_ja,'') AS name_ja,
            COALESCE(ko.name,'') AS name_ko,
            COALESCE(p.image_url,'') AS image_url
        FROM prints p
        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
        WHERE p.print_id=?
        """,
        (print_id,),
    ).fetchone()
    return dict(row) if row else None

def db_exists(path: str) -> bool:
    p = Path(path)
    return p.exists() and p.is_file() and p.stat().st_size > 0
