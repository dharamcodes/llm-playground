// Shared in-memory state for the regression suite.
// Values are cached with bru.setVar only (runtime variables), so a run never
// mutates tracked environment files such as environments/dev.bru.
const setShared = (bru, key, value) => {
  bru.setVar(key, value);
};

const getShared = (bru, key) => bru.getVar(key);

module.exports = { setShared, getShared };
