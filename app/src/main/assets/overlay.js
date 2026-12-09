function camperOverlay(pitch, roll, threshold) {
  if (![pitch, roll, threshold].every(value => typeof value === "number" && Number.isFinite(value)) ||
      threshold < 0) return null;

  const front = Math.abs(pitch) > threshold ? Math.sign(pitch) : 0;
  const left = Math.abs(roll) > threshold ? Math.sign(roll) : 0;
  const corners = [
    ["front-left", front, left],
    ["front-right", front, -left],
    ["rear-left", -front, left],
    ["rear-right", -front, -left]
  ];
  return Object.fromEntries(corners.map(([name, pitchSide, rollSide]) => {
    const level = pitchSide && rollSide && pitchSide !== rollSide ? 0 : pitchSide + rollSide;
    return [name, level > 0 ? "high" : level < 0 ? "low" : "neutral"];
  }));
}

if (typeof module !== "undefined") module.exports = { camperOverlay };
