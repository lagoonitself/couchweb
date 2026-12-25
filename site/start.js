/* Runs before anything is drawn, so the page never shows its plain version first. */
const root = document.documentElement, agent = navigator.userAgent;
root.classList.add("js");
/* With motion, the opening is a room you move through. Without, everything is simply there. */
if (!matchMedia("(prefers-reduced-motion: reduce)").matches && window.WebGL2RenderingContext) root.classList.add("moving");
/* The big button offers what this device can run. iPhones and iPads have no app, and an iPad says it is a Mac. */
const apple = /iPhone|iPad/i.test(agent) || (/Mac/i.test(agent) && navigator.maxTouchPoints > 1);
const on = /Android/i.test(agent) ? (/\bTV\b|AFT|BRAVIA|GoogleTV/i.test(agent) ? "tv" : "android") : apple ? "" : /Windows/i.test(agent) ? "windows" : /Mac/i.test(agent) ? "mac" : /Linux|X11/i.test(agent) && !/CrOS|Tizen|Web0S/i.test(agent) ? "linux" : "";
if (on) root.dataset.on = on;
