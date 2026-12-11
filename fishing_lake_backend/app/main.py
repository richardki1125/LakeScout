from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.db.database import close_db_pool
from app.routers import admin, lakes, users


@asynccontextmanager
async def lifespan(_app: FastAPI):
    yield
    close_db_pool()


app = FastAPI(
    title="Horgásztó Directory API",
    description="FastAPI Backend PostgreSQL/PostGIS adatbázis-sémával és 3-szintű RBAC jogosultságkezeléssel",
    version="1.1.0",
    lifespan=lifespan,
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(lakes.router)
app.include_router(users.router)
app.include_router(admin.router)


@app.get("/")
def root():
    return {
        "status": "online",
        "message": "Horgásztó API fut!",
        "docs": "http://127.0.0.1:8000/docs",
    }
