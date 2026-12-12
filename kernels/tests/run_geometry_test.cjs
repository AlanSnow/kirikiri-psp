const fs = require("fs");
WebAssembly.instantiate(fs.readFileSync(process.argv[2])).then(({ instance }) => {
    for (const [w, h] of [[1280, 720], [1920, 1080], [800, 600], [1365, 767], [4096, 4096]]) {
        const failure = instance.exports.runGeometryTests(w, h);
        if (failure) throw Error(w + "x" + h + ": " + failure);
        console.log("PASS " + w + "x" + h);
    }
}).catch(error => {
    console.error(error);
    process.exit(1);
});
