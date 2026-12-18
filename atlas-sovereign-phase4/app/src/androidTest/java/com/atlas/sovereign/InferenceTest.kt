package com.atlas.sovereign

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.atlas.sovereign.core.*
import com.atlas.sovereign.runtime.LocalInference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class InferenceTest {
    @Test fun realModelGeneratesAndReusesLocalSession(){
        val path=InstrumentationRegistry.getArguments().getString("modelPath") ?: error("Real GGUF model path required")
        val file=File(path);assertTrue("Missing real model",file.isFile&&file.length()>100_000_000)
        LocalInference().use { engine ->
            engine.beginRequest()
            val first=engine.generate(file,"verified-qwen-fixture",emptyList(),"What is 2 + 3? Answer with the number only.",RuntimeConfig(2,512,16),0f)
            println("ATLAS REAL INFERENCE: "+first.text+" | "+first.stats)
            assertFalse(first.stats.cancelled)
            assertTrue("No generated tokens",first.stats.generatedTokens>0)
            assertTrue("Unexpected math probe: "+first.text,Regex("(^|[^0-9])5([^0-9]|$)").containsMatchIn(first.text))
            assertTrue("Model cache unavailable",engine.isLoaded("verified-qwen-fixture"))
            engine.beginRequest()
            val history=listOf(ChatTurn("user","The codeword for this test is apple."),ChatTurn("assistant","Understood."))
            val next=engine.generate(file,"verified-qwen-fixture",history,"What is the codeword? Reply with just the word.",RuntimeConfig(2,512,16),0f)
            println("ATLAS CONTEXT INFERENCE: "+next.text+" | "+next.stats)
            assertFalse(next.stats.cancelled)
            assertTrue(next.stats.generatedTokens>0)
            assertTrue("Expected the test codeword",next.text.contains("apple",true))
            val question="Give me three short numbered steps to clean my desk."
            engine.beginRequest()
            val plan=engine.generate(file,"verified-qwen-fixture",emptyList(),question,RuntimeConfig(2,1024,96),0f,task=Task.PLAN)
            val quality=Thinking.assess(Task.PLAN,plan.text,plan.stats.generatedTokens>=96)
            println("ATLAS PLAN: "+plan.text.replace("\n"," | ")+" • "+quality.label)
            assertTrue("No usable checklist: "+plan.text,quality.steps.size >= 2)
            val review=Thinking.reviewRequest(question,plan.text)
            engine.beginRequest()
            val revised=engine.generate(file,"verified-qwen-fixture",review.history,review.prompt,RuntimeConfig(2,1024,80),0f,task=review.task)
            println("ATLAS REVIEW: "+revised.text.replace("\n"," | "))
            assertTrue(revised.text.isNotBlank() && !revised.stats.cancelled)
            engine.beginRequest()
            val choice=engine.generate(file,"verified-qwen-fixture",emptyList(),
                "Compare walking and cycling to school. The priority is a shorter travel time.",RuntimeConfig(2,1024,100),0f,task=Task.COMPARE)
            val check=Thinking.assess(Task.COMPARE,choice.text,choice.stats.generatedTokens >= 100)
            val response=check.present(choice.text)
            println("ATLAS COMPARISON: "+response.replace("\n"," | ")+" / "+check.label)
            assertTrue(Regex("""(?im)^choice:""").findAll(response.replace("*","")).count() <= 1)
            assertTrue(choice.text.isNotBlank() && !choice.stats.cancelled)
            engine.beginRequest()
            val code=engine.generate(file,"verified-qwen-fixture",emptyList(),CodeTools.prompt(CodeTools.FUNCTIONS,
                "Write a Kotlin function named doubleValue that takes one Int and returns it multiplied by 2.",
                "",emptyList()),RuntimeConfig(2,2048,128),0f,task=Task.CODE)
            val snippet=CodeTools.extract(code.text)
            println("ATLAS CODE: "+snippet.replace("\n"," | "))
            assertTrue("No Kotlin function in draft",snippet.contains("fun ") && !code.stats.cancelled)
            val c=InstrumentationRegistry.getInstrumentation().targetContext
            val db="inference-draft-test"
            try {
                Project(c,db).use { project ->
                    val path=CodeTools.FUNCTIONS
                    val before=project.read(path)
                    val after=CodeTools.edit(before,0,0,snippet)
                    project.save(path,before,after)
                    assertTrue(project.read(path).contains(snippet))
                    assertEquals(before,project.undo(path,after))
                }
            } finally {c.deleteDatabase(db)}
        }
    }
    @Test fun cancelledRequestDoesNotLoadModel() {
        LocalInference().use { session ->
            session.beginRequest();session.cancel()
            val result=session.generate(File("/nonexistent/model.gguf"),"missing",emptyList(),"Say hello",RuntimeConfig(1,512,16),0f)
            assertTrue(result.stats.cancelled)
            assertEquals(0L,result.stats.generatedTokens)
        }
    }
}
