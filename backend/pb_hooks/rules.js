// Rules shared by the hooks, kept free of PocketBase APIs so they can be tested with plain Node
// (backend/scripts/test_rules.mjs). Load with require(`${__hooks}/rules.js`) inside a handler:
// handlers run in isolated contexts and can't see top-level variables of the hook file.

/** FR-02. Same rule and limit as GroupName in the app; JS and Kotlin both count UTF-16 units. */
const GROUP_NAME_MAX = 40

function groupNameProblem(name) {
  const trimmed = String(name || "").trim()
  if (!trimmed) return "A group needs a name."
  if (trimmed.length > GROUP_NAME_MAX) {
    return `Group names are at most ${GROUP_NAME_MAX} characters.`
  }
  return null
}

module.exports = { GROUP_NAME_MAX, groupNameProblem }
