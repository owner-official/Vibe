const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_sonora_123";
const BOB_UID = "bob_sonora_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validTrackCreate(trackId, ts) {
  return {
    trackId,
    title: "Neon Rain Boulevard",
    artist: "Sonora Synth Lab",
    album: "Midnight Frequencies",
    durationMs: 42000,
    artworkResKey: "midnight",
    sourceType: "STUDIO",
    genre: "Synthwave",
    createdAt: ts,
    updatedAt: ts,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("favorites").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("playlists").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("history").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("studio_neon_rain")
      .set(validTrackCreate("studio_neon_rain", now))
  );
});

test("User profile: owner create/update succeeds; cross-user get & shadow fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Vinyl",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cross-user PII read rejected
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Shadow update with ghost field rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Time Traveler",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Favorites: Kotlin create/list/delete succeed; @DocumentId 'id' key & cross-user fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  // Empty subcollection list succeeds for owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("favorites").get()
  );

  // Valid create matching MusicRepository.toggleFavorite
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("studio_neon_rain")
      .set(validTrackCreate("studio_neon_rain", ts))
  );

  // Reject payload containing redundant @DocumentId 'id' field
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("studio_solar_drift")
      .set({
        id: "studio_solar_drift",
        ...validTrackCreate("studio_solar_drift", ts),
      })
  );

  // Reject mismatched trackId vs document ID
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("studio_solar_drift")
      .set(validTrackCreate("studio_neon_rain", ts))
  );

  // Reject cross-user read and delete
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("favorites").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("studio_neon_rain")
      .delete()
  );

  // Owner delete succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("favorites")
      .doc("studio_neon_rain")
      .delete()
  );
});

test("Playlists & nested tracks: owner CRUD & parent-gate succeed; orphaned track & immutable createdAt fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Parent gate: adding track to non-existent playlist fails
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("missing_pl")
      .collection("tracks")
      .doc("studio_neon_rain")
      .set(validTrackCreate("studio_neon_rain", created))
  );

  // Create playlist
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_night").set({
      name: "Late Night Drive",
      description: "Analog synths and warm bass",
      coverKey: "midnight",
      trackCount: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Add track to existing playlist
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .collection("tracks")
      .doc("studio_neon_rain")
      .set(validTrackCreate("studio_neon_rain", created))
  );

  // Action-based update: trackCount update succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .update({
        trackCount: 1,
        updatedAt: new Date(Date.now() - 2000),
      })
  );

  // Action-based update: metadata rename succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .update({
        name: "Obsidian Highway",
        description: "Updated mix",
        coverKey: "velvet",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .update({
        createdAt: new Date(Date.now() - 500),
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject invalid coverKey enum
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .update({
        name: "Bad Cover",
        description: "",
        coverKey: "invalid_key",
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // List tracks succeeds for owner, fails for Bob
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .collection("tracks")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_night")
      .collection("tracks")
      .get()
  );
});

test("Listening history: owner upsert & playCount increment succeed; negative playCount fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("itunes_999001")
      .set({
        ...validTrackCreate("itunes_999001", created),
        sourceType: "STREAM",
        audioUrl: "https://audio-ssl.itunes.apple.com/sample.m4a",
        artworkUrl: "https://is1-ssl.mzstatic.com/image/thumb/600x600bb.jpg",
        playCount: 1,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("itunes_999001")
      .update({
        title: "Neon Rain Boulevard",
        artist: "Sonora Synth Lab",
        album: "Midnight Frequencies",
        durationMs: 42000,
        sourceType: "STREAM",
        genre: "Synthwave",
        playCount: 2,
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("history")
      .doc("itunes_999001")
      .update({
        playCount: 0,
        updatedAt: new Date(Date.now() - 500),
      })
  );
});
