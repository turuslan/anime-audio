import { MigrationInterface, QueryRunner } from "typeorm";

export class Migrate1791379879476 implements MigrationInterface {
    name = 'Migrate1791379879476'

    public async up(queryRunner: QueryRunner): Promise<void> {
        await queryRunner.query(`
            CREATE TABLE "DbMediaRoot" (
                "rootUid" text PRIMARY KEY NOT NULL,
                "lastItemUid" text NOT NULL,
                "lastItemTime" integer,
                "lastListenTime" integer NOT NULL
            )
        `);
    }

    public async down(queryRunner: QueryRunner): Promise<void> {
        await queryRunner.query(`
            DROP TABLE "DbMediaRoot"
        `);
    }

}
