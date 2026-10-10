import * as TypeOrm from "typeorm";
import * as Url from "node:url";
import type { IDbMediaRoot, Uid } from "./api/types";
import betterSqlite3 from "better-sqlite3";

const db_path = Url.fileURLToPath(
  Url.resolve(import.meta.url, "../anime-audio.db"),
);
const migrations_path = Url.fileURLToPath(
  Url.resolve(import.meta.url, "migrations/*.ts"),
);

@TypeOrm.Entity("DbMediaRoot")
export class DbMediaRoot implements IDbMediaRoot {
  @TypeOrm.PrimaryColumn("text")
  rootUid: Uid = undefined!;
  @TypeOrm.Column("text")
  lastItemUid: Uid = undefined!;
  @TypeOrm.Column("integer", { nullable: true })
  lastItemTime: number | null = undefined!;
  @TypeOrm.Column("integer")
  lastListenTime: number = undefined!;
}

const db = new TypeOrm.DataSource({
  type: "better-sqlite3",
  database: db_path,
  entities: [DbMediaRoot],
  migrations: [migrations_path],
  driver: betterSqlite3,
});
export const AppDataSource = db;
let _db_ready: Promise<DbReady> = null!;
export async function dbReady() {
  _db_ready ??= db.initialize()
    .then(async () => await db.runMigrations())
    .then(() => new DbReady());
  return await _db_ready;
}

class DbReady {
  async mediaRoots(): Promise<DbMediaRoot[]> {
    return await db.manager.find(DbMediaRoot);
  }
  async mediaRoot(rootUid: Uid): Promise<DbMediaRoot | null> {
    return await db.manager.findOne(DbMediaRoot, { where: { rootUid } });
  }
  async updateTime(
    rootUid: Uid,
    lastItemUid: Uid,
    lastItemTime: number | null,
    lastListenTime: number,
  ) {
    await db.manager.upsert(DbMediaRoot, {
      rootUid,
      lastItemUid,
      lastItemTime,
      lastListenTime,
    }, ["rootUid"]);
  }
}
