from fastapi import FastAPI, HTTPException, status
from fastapi.middleware.cors import CORSMiddleware

from app.db.database import get_db_connection
from app.schemas.lake import LakeCreate, LakeUpdate
from app.schemas.user import UserRegister, UserLogin

app = FastAPI(
    title="Horgásztó Directory API",
    description="FastAPI Backend az új PostgreSQL/PostGIS adatbázis-sémával",
    version="1.0.0",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/")
def root():
    return {
        "status": "online",
        "message": "Horgásztó API fut!",
        "docs": "http://127.0.0.1:8000/docs",
    }


# ============================================================================
# HORGÁSZTAVAK ENDPOINTOK
# ============================================================================

@app.get("/api/lakes")
def get_all_lakes():
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            query = """
            SELECT 
                lake_id, name, description, county, nearest_settlement,
                price_per_day, fish_types, contact_phone, rules, owner_id,
                ST_Y(location::geometry) AS lat,
                ST_X(location::geometry) AS lon
            FROM lakes
            ORDER BY lake_id DESC;
            """
            cursor.execute(query)
            lakes = cursor.fetchall()
            
            for lake in lakes:
                if lake.get("price_per_day") is not None:
                    lake["price_per_day"] = float(lake["price_per_day"])
            return lakes
    finally:
        conn.close()


@app.get("/api/lakes/{lake_id}")
def get_lake_by_id(lake_id: int):
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            query = """
            SELECT 
                l.lake_id, l.name, l.description, l.county, l.nearest_settlement,
                l.price_per_day, l.fish_types, l.contact_phone, l.rules, l.owner_id,
                u.username AS owner_username, u.email AS owner_email,
                ST_Y(l.location::geometry) AS lat,
                ST_X(l.location::geometry) AS lon
            FROM lakes l
            LEFT JOIN users u ON l.owner_id = u.user_id
            WHERE l.lake_id = %s;
            """
            cursor.execute(query, (lake_id,))
            lake = cursor.fetchone()
            
            if not lake:
                raise HTTPException(status_code=404, detail="A horgásztó nem található.")
                
            if lake.get("price_per_day") is not None:
                lake["price_per_day"] = float(lake["price_per_day"])
            return lake
    finally:
        conn.close()


@app.post("/api/lakes", status_code=status.HTTP_201_CREATED)
def create_lake(lake: LakeCreate):
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            query = """
            INSERT INTO lakes (
                name, description, county, nearest_settlement, price_per_day, 
                fish_types, contact_phone, rules, owner_id, location
            )
            VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography)
            RETURNING lake_id;
            """
            cursor.execute(query, (
                lake.name, lake.description, lake.county, lake.nearest_settlement,
                lake.price_per_day, lake.fish_types, lake.contact_phone, lake.rules,
                lake.owner_id, lake.lon, lake.lat
            ))
            new_id = cursor.fetchone()["lake_id"]
            conn.commit()
            return {"message": "Tó sikeresen létrehozva!", "lake_id": new_id}
    except Exception as e:
        conn.rollback()
        raise HTTPException(status_code=400, detail=f"Hiba a mentés során: {str(e)}")
    finally:
        conn.close()


@app.put("/api/lakes/{lake_id}")
def update_lake(lake_id: int, data: LakeUpdate):
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            query = """
            UPDATE lakes
            SET 
                name = COALESCE(%s, name),
                description = COALESCE(%s, description),
                price_per_day = COALESCE(%s, price_per_day),
                fish_types = COALESCE(%s, fish_types),
                contact_phone = COALESCE(%s, contact_phone),
                rules = COALESCE(%s, rules),
                owner_id = COALESCE(%s, owner_id)
            WHERE lake_id = %s;
            """
            cursor.execute(query, (
                data.name, data.description, data.price_per_day,
                data.fish_types, data.contact_phone, data.rules,
                data.owner_id, lake_id
            ))
            if cursor.rowcount == 0:
                raise HTTPException(status_code=404, detail="A tó nem található.")
            conn.commit()
            return {"message": "A tó adatai sikeresen frissültek!"}
    finally:
        conn.close()


@app.delete("/api/lakes/{lake_id}")
def delete_lake(lake_id: int):
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            cursor.execute("DELETE FROM lakes WHERE lake_id = %s;", (lake_id,))
            if cursor.rowcount == 0:
                raise HTTPException(status_code=404, detail="A tó nem található.")
            conn.commit()
            return {"message": "Horgásztó törölve."}
    finally:
        conn.close()


# ============================================================================
# FELHASZNÁLÓI ENDPOINTOK
# ============================================================================

@app.post("/api/users/register", status_code=status.HTTP_201_CREATED)
def register_user(user: UserRegister):
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            cursor.execute("SELECT user_id FROM users WHERE email = %s OR username = %s;", (user.email, user.username))
            if cursor.fetchone():
                raise HTTPException(status_code=400, detail="Ezzel az email címmel vagy felhasználónévvel már regisztráltak.")
                
            query = """
            INSERT INTO users (username, email, password_hash, role)
            VALUES (%s, %s, %s, %s)
            RETURNING user_id, username, email, role;
            """
            cursor.execute(query, (user.username, user.email, user.password, user.role))
            new_user = cursor.fetchone()
            conn.commit()
            return {"message": "Regisztráció sikeres!", "user": new_user}
    finally:
        conn.close()


@app.post("/api/users/login")
def login_user(user: UserLogin):
    conn = get_db_connection()
    try:
        with conn.cursor() as cursor:
            cursor.execute(
                "SELECT user_id, username, email, role, password_hash FROM users WHERE email = %s;",
                (user.email,)
            )
            db_user = cursor.fetchone()
            
            if not db_user or db_user["password_hash"] != user.password:
                raise HTTPException(status_code=401, detail="Hibás email cím vagy jelszó.")
                
            return {
                "message": "Sikeres bejelentkezés!",
                "user_id": db_user["user_id"],
                "username": db_user["username"],
                "email": db_user["email"],
                "role": db_user["role"]
            }
    finally:
        conn.close()