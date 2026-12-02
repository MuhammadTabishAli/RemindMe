const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

function buildValidTaskPayload(uid, overrides = {}) {
  const pastTime = new Date(Date.now() - 5000);
  return {
    userId: uid,
    title: "Shaam 6 baje doodh lena hai",
    originalTranscript: "Aaj shaam 6 baje doodh aur anda lena yaad dilana",
    spokenConfirmation: "Theek hai, aaj shaam 6 baje doodh lene ka reminder set kar diya hai.",
    category: "SHOPPING",
    priority: "HIGH",
    recurrence: "NONE",
    alertMode: "SILENT",
    completed: false,
    dueAtMillis: Date.now() + 3600_000,
    snoozeCount: 0,
    createdAt: pastTime,
    updatedAt: pastTime,
    ...overrides,
  };
}

test("Unauthenticated user: cannot read, list, or write tasks", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("tasks").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").set(
      buildValidTaskPayload(ALICE_UID)
    )
  );
});

test("Authenticated owner: valid create, list (empty & populated), toggle, snooze, alertMode switch, edit, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const tasksCol = aliceDb.collection("users").doc(ALICE_UID).collection("tasks");

  // Empty list query succeeds
  await assertSucceeds(tasksCol.get());

  // Create without optional dueAtMillis (null keys omitted by Kotlin .filterValues { it != null })
  const noDuePayload = buildValidTaskPayload(ALICE_UID);
  delete noDuePayload.dueAtMillis;
  await assertSucceeds(tasksCol.doc("task_1").set(noDuePayload));

  // Create with dueAtMillis
  await assertSucceeds(tasksCol.doc("task_2").set(buildValidTaskPayload(ALICE_UID)));

  // Populated list query succeeds
  await assertSucceeds(tasksCol.get());

  // Toggle completed action
  await assertSucceeds(
    tasksCol.doc("task_2").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Switch alertMode directly from task card
  await assertSucceeds(
    tasksCol.doc("task_2").update({
      alertMode: "ALARM",
      updatedAt: new Date(Date.now() - 800),
    })
  );

  // Snooze / recurring advance action
  await assertSucceeds(
    tasksCol.doc("task_2").update({
      dueAtMillis: Date.now() + 7200_000,
      snoozeCount: 1,
      completed: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Edit task details action including alertMode
  await assertSucceeds(
    tasksCol.doc("task_2").update({
      title: "Take morning medicine and milk",
      category: "HEALTH",
      priority: "URGENT",
      recurrence: "DAILY",
      alertMode: "NOTIFICATION",
      dueAtMillis: Date.now() + 86400_000,
      completed: false,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Delete succeeds
  await assertSucceeds(tasksCol.doc("task_1").delete());
});

test("Shadow updates, ghost keys, @DocumentId 'id' leakage, immutable field mutations, and invalid enums fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const tasksCol = aliceDb.collection("users").doc(ALICE_UID).collection("tasks");

  await assertSucceeds(tasksCol.doc("task_1").set(buildValidTaskPayload(ALICE_UID)));

  // Reject 'id' field inside body (@DocumentId guard)
  await assertFails(
    tasksCol.doc("task_bad_id").set({
      ...buildValidTaskPayload(ALICE_UID),
      id: "task_bad_id",
    })
  );

  // Reject ghost field on create
  await assertFails(
    tasksCol.doc("task_ghost").set({
      ...buildValidTaskPayload(ALICE_UID),
      isAdmin: true,
    })
  );

  // Reject invalid category enum
  await assertFails(
    tasksCol.doc("task_bad_cat").set(
      buildValidTaskPayload(ALICE_UID, { category: "INVALID_CAT" })
    )
  );

  // Reject invalid alertMode enum
  await assertFails(
    tasksCol.doc("task_bad_alert").set(
      buildValidTaskPayload(ALICE_UID, { alertMode: "SIREN" })
    )
  );

  // Reject future timestamp
  await assertFails(
    tasksCol.doc("task_future").set(
      buildValidTaskPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60_000) })
    )
  );

  // Reject immutable createdAt update
  await assertFails(
    tasksCol.doc("task_1").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Reject immutable userId update
  await assertFails(
    tasksCol.doc("task_1").update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Cross-user isolation: Alice cannot read, list, create, update, or delete Bob's tasks", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore()
      .collection("users").doc(BOB_UID).collection("tasks").doc("bob_task")
      .set(buildValidTaskPayload(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobTasks = aliceDb.collection("users").doc(BOB_UID).collection("tasks");

  await assertFails(bobTasks.get());
  await assertFails(bobTasks.doc("bob_task").get());
  await assertFails(bobTasks.doc("bob_task").update({ completed: true, updatedAt: new Date(Date.now() - 500) }));
  await assertFails(bobTasks.doc("bob_task").delete());
  await assertFails(bobTasks.doc("alice_inject").set(buildValidTaskPayload(ALICE_UID)));
});
