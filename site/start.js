/* Runs before anything is drawn, so the page never shows its plain version first. */
document.documentElement.classList.add("js");
/* The big button offers what this device can run. */
const agent = navigator.userAgent, on = /Android/i.test(agent) ? "android" : /iPhone|iPad/i.test(agent) || (/Mac/i.test(agent) && navigator.maxTouchPoints > 1) ? "" : /Windows/i.test(agent) ? "windows" : /Mac/i.test(agent) ? "mac" : /Linux|X11/i.test(agent) && !/CrOS/i.test(agent) ? "linux" : "";
if (on) document.documentElement.dataset.on = on;
