export default async ({ slidep, fs }) => {
  const deck = await slidep.open('考研知识库问答-项目汇报-2026-12-25.pptx');
  for (const name of ['16.slide', '17.slide', '18.slide', '19.slide']) {
    const { pageIndex, slideCount } = await deck.page.append({
      dslFile: 'slides/' + name,
    });
    const receipt = JSON.stringify({ source: name, pageIndex, slideCount });
    fs.appendFileSync('write-progress.jsonl', receipt + '\n');
    console.log(receipt);
  }
  return { written: 4 };
};
