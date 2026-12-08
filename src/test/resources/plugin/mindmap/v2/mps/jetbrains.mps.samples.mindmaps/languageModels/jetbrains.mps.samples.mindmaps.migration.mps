<?xml version="1.0" encoding="UTF-8"?>
<model ref="r:dafb31aa-6540-48c2-a8c6-3222794ad5a5(jetbrains.mps.samples.mindmaps.migration)">
  <persistence version="9" />
  <languages>
    <use id="90746344-04fd-4286-97d5-b46ae6a81709" name="jetbrains.mps.lang.migration" version="2" />
    <use id="f3061a53-9226-4cc5-a443-f952ceaf5816" name="jetbrains.mps.baseLanguage" version="12" />
    <use id="c7d5b9dd-a05f-4be2-bc73-f2e16994cc67" name="jetbrains.mps.baseLanguage.lightweightdsl" version="1" />
    <use id="ceab5195-25ea-4f22-9b92-103b95ca8c0c" name="jetbrains.mps.lang.core" version="2" />
  </languages>
  <imports>
    <import index="wyt6" ref="6354ebe7-c22a-4a0f-ac54-50b52ab9b065/java:java.lang(JDK/)" />
    <import index="lui2" ref="8865b7a8-5271-43d3-884c-6fd1d9cfdd34/java:org.jetbrains.mps.openapi.module(MPS.OpenAPI/)" />
    <import index="mhbf" ref="8865b7a8-5271-43d3-884c-6fd1d9cfdd34/java:org.jetbrains.mps.openapi.model(MPS.OpenAPI/)" />
    <import index="c17a" ref="8865b7a8-5271-43d3-884c-6fd1d9cfdd34/java:org.jetbrains.mps.openapi.language(MPS.OpenAPI/)" />
    <import index="2k9e" ref="6ed54515-acc8-4d1e-a16c-9fd6cfe951ea/java:jetbrains.mps.smodel.adapter.structure(MPS.Core/)" />
    <import index="slm6" ref="90746344-04fd-4286-97d5-b46ae6a81709/r:52a3d974-bd4f-4651-ba6e-a2de5e336d95(jetbrains.mps.lang.migration/jetbrains.mps.lang.migration.methods)" />
  </imports>
  <registry>
    <language id="f3061a53-9226-4cc5-a443-f952ceaf5816" name="jetbrains.mps.baseLanguage">
      <concept id="1080223426719" name="jetbrains.mps.baseLanguage.structure.OrExpression" flags="nn" index="22lmx$" />
      <concept id="1202948039474" name="jetbrains.mps.baseLanguage.structure.InstanceMethodCallOperation" flags="nn" index="liA8E" />
      <concept id="1154032098014" name="jetbrains.mps.baseLanguage.structure.AbstractLoopStatement" flags="nn" index="2LF5Ji">
        <child id="1154032183016" name="body" index="2LFqv$" />
      </concept>
      <concept id="1197027756228" name="jetbrains.mps.baseLanguage.structure.DotExpression" flags="nn" index="2OqwBi">
        <child id="1197027771414" name="operand" index="2Oq$k0" />
        <child id="1197027833540" name="operation" index="2OqNvi" />
      </concept>
      <concept id="1070475926800" name="jetbrains.mps.baseLanguage.structure.StringLiteral" flags="nn" index="Xl_RD">
        <property id="1070475926801" name="value" index="Xl_RC" />
      </concept>
      <concept id="1081236700937" name="jetbrains.mps.baseLanguage.structure.StaticMethodCall" flags="nn" index="2YIFZM">
        <reference id="1144433194310" name="classConcept" index="1Pybhc" />
      </concept>
      <concept id="1070534058343" name="jetbrains.mps.baseLanguage.structure.NullLiteral" flags="nn" index="10Nm6u" />
      <concept id="1070534644030" name="jetbrains.mps.baseLanguage.structure.BooleanType" flags="in" index="10P_77" />
      <concept id="1068390468198" name="jetbrains.mps.baseLanguage.structure.ClassConcept" flags="ig" index="312cEu">
        <child id="1165602531693" name="superclass" index="1zkMxy" />
      </concept>
      <concept id="1068431474542" name="jetbrains.mps.baseLanguage.structure.VariableDeclaration" flags="ng" index="33uBYm">
        <child id="1068431790190" name="initializer" index="33vP2m" />
      </concept>
      <concept id="1068498886296" name="jetbrains.mps.baseLanguage.structure.VariableReference" flags="nn" index="37vLTw">
        <reference id="1068581517664" name="variableDeclaration" index="3cqZAo" />
      </concept>
      <concept id="1225271177708" name="jetbrains.mps.baseLanguage.structure.StringType" flags="in" index="17QB3L" />
      <concept id="4972933694980447171" name="jetbrains.mps.baseLanguage.structure.BaseVariableDeclaration" flags="ng" index="19Szcq">
        <child id="5680397130376446158" name="type" index="1tU5fm" />
      </concept>
      <concept id="4269842503726207156" name="jetbrains.mps.baseLanguage.structure.LongLiteral" flags="nn" index="1adDum">
        <property id="4269842503726207157" name="value" index="1adDun" />
      </concept>
      <concept id="1068580123132" name="jetbrains.mps.baseLanguage.structure.BaseMethodDeclaration" flags="ng" index="3clF44">
        <child id="1068580123133" name="returnType" index="3clF45" />
        <child id="1068580123134" name="parameter" index="3clF46" />
        <child id="1068580123135" name="body" index="3clF47" />
      </concept>
      <concept id="1068580123152" name="jetbrains.mps.baseLanguage.structure.EqualsExpression" flags="nn" index="3clFbC" />
      <concept id="1068580123155" name="jetbrains.mps.baseLanguage.structure.ExpressionStatement" flags="nn" index="3clFbF">
        <child id="1068580123156" name="expression" index="3clFbG" />
      </concept>
      <concept id="1068580123159" name="jetbrains.mps.baseLanguage.structure.IfStatement" flags="nn" index="3clFbJ">
        <child id="1068580123160" name="condition" index="3clFbw" />
        <child id="1068580123161" name="ifTrue" index="3clFbx" />
      </concept>
      <concept id="1068580123136" name="jetbrains.mps.baseLanguage.structure.StatementList" flags="sn" stub="5293379017992965193" index="3clFbS">
        <child id="1068581517665" name="statement" index="3cqZAp" />
      </concept>
      <concept id="1068581242864" name="jetbrains.mps.baseLanguage.structure.LocalVariableDeclarationStatement" flags="nn" index="3cpWs8">
        <child id="1068581242865" name="localVariableDeclaration" index="3cpWs9" />
      </concept>
      <concept id="1068581242863" name="jetbrains.mps.baseLanguage.structure.LocalVariableDeclaration" flags="nr" index="3cpWsn" />
      <concept id="1204053956946" name="jetbrains.mps.baseLanguage.structure.IMethodCall" flags="ngI" index="1ndlxa">
        <reference id="1068499141037" name="baseMethodDeclaration" index="37wK5l" />
        <child id="1068499141038" name="actualArgument" index="37wK5m" />
      </concept>
      <concept id="1107461130800" name="jetbrains.mps.baseLanguage.structure.Classifier" flags="ng" index="3pOWGL">
        <child id="5375687026011219971" name="member" index="jymVt" unordered="true" />
      </concept>
      <concept id="1107535904670" name="jetbrains.mps.baseLanguage.structure.ClassifierType" flags="in" index="3uibUv">
        <reference id="1107535924139" name="classifier" index="3uigEE" />
      </concept>
      <concept id="1081773326031" name="jetbrains.mps.baseLanguage.structure.BinaryOperation" flags="nn" index="3uHJSO">
        <child id="1081773367579" name="rightExpression" index="3uHU7w" />
        <child id="1081773367580" name="leftExpression" index="3uHU7B" />
      </concept>
      <concept id="1178549954367" name="jetbrains.mps.baseLanguage.structure.IVisible" flags="ngI" index="1B3ioH">
        <child id="1178549979242" name="visibility" index="1B3o_S" />
      </concept>
      <concept id="1144226303539" name="jetbrains.mps.baseLanguage.structure.ForeachStatement" flags="nn" index="1DcWWT">
        <child id="1144226360166" name="iterable" index="1DdaDG" />
      </concept>
      <concept id="1144230876926" name="jetbrains.mps.baseLanguage.structure.AbstractForStatement" flags="nn" index="1DupvO">
        <child id="1144230900587" name="variable" index="1Duv9x" />
      </concept>
      <concept id="1163668896201" name="jetbrains.mps.baseLanguage.structure.TernaryOperatorExpression" flags="nn" index="3K4zz7">
        <child id="1163668914799" name="condition" index="3K4Cdx" />
        <child id="1163668922816" name="ifTrue" index="3K4E3e" />
        <child id="1163668934364" name="ifFalse" index="3K4GZi" />
      </concept>
      <concept id="1146644602865" name="jetbrains.mps.baseLanguage.structure.PublicVisibility" flags="nn" index="3Tm1VV" />
    </language>
    <language id="c7d5b9dd-a05f-4be2-bc73-f2e16994cc67" name="jetbrains.mps.baseLanguage.lightweightdsl">
      <concept id="8880393040217246788" name="jetbrains.mps.baseLanguage.lightweightdsl.structure.MethodParameterInstance" flags="ig" index="ffn8J">
        <reference id="8880393040217294897" name="decl" index="ffrpq" />
      </concept>
      <concept id="3751132065236767083" name="jetbrains.mps.baseLanguage.lightweightdsl.structure.DependentTypeInstance" flags="ig" index="q3mfm">
        <reference id="3751132065236767084" name="decl" index="q3mfh" />
        <reference id="9097849371505568270" name="point" index="1QQUv3" />
      </concept>
      <concept id="3751132065236767060" name="jetbrains.mps.baseLanguage.lightweightdsl.structure.MethodInstance" flags="ig" index="q3mfD">
        <reference id="19209059688387895" name="decl" index="2VtyIY" />
      </concept>
      <concept id="6478870542308708689" name="jetbrains.mps.baseLanguage.lightweightdsl.structure.PropertyInstance" flags="ig" index="3tT0cZ">
        <reference id="8585153554445465961" name="decl" index="25KYV2" />
      </concept>
      <concept id="6478870542308871875" name="jetbrains.mps.baseLanguage.lightweightdsl.structure.BooleanPropertyInstance" flags="ig" index="3tYpMH">
        <property id="6478870542308871876" name="value" index="3tYpME" />
      </concept>
      <concept id="6478870542308871428" name="jetbrains.mps.baseLanguage.lightweightdsl.structure.StringPropertyInstance" flags="ig" index="3tYpXE">
        <property id="6478870542308871429" name="value" index="3tYpXF" />
      </concept>
    </language>
    <language id="ceab5195-25ea-4f22-9b92-103b95ca8c0c" name="jetbrains.mps.lang.core">
      <concept id="1169194658468" name="jetbrains.mps.lang.core.structure.INamedConcept" flags="ngI" index="TrEIO">
        <property id="1169194664001" name="name" index="TrG5h" />
      </concept>
    </language>
    <language id="90746344-04fd-4286-97d5-b46ae6a81709" name="jetbrains.mps.lang.migration">
      <concept id="8352104482584315555" name="jetbrains.mps.lang.migration.structure.MigrationScript" flags="ig" index="3SyAh_">
        <property id="5820409521797704727" name="fromVersion" index="qMTe8" />
      </concept>
    </language>
  </registry>
  <node concept="3SyAh_" id="6fFytDeO001">
    <property role="TrG5h" value="MigrateV0ToV1" />
    <property role="qMTe8" value="0" />
    <node concept="3uibUv" id="8gWwHoF2E7" role="1zkMxy">
      <ref role="3uigEE" to="slm6:5TUCQr2ybBO" resolve="HasMigrationScriptReference" />
    </node>
    <node concept="3Tm1VV" id="8gWwHoF2E8" role="1B3o_S" />
    <node concept="3tYpMH" id="8gWwHoF2E9" role="jymVt">
      <property role="TrG5h" value="isRerunnable" />
      <property role="3tYpME" value="true" />
      <ref role="25KYV2" to="slm6:1JWcQ2VeWIs" resolve="isRerunnable" />
      <node concept="3Tm1VV" id="8gWwHoF2Ea" role="1B3o_S" />
      <node concept="10P_77" id="8gWwHoF2Eb" role="1tU5fm" />
    </node>
    <node concept="3tYpXE" id="8gWwHoF2Ec" role="jymVt">
      <property role="TrG5h" value="description" />
      <property role="3tYpXF" value="Populate MindMap summary and Thought priority from v1" />
      <ref role="25KYV2" to="slm6:1_lSsE3RFpE" resolve="description" />
      <node concept="3Tm1VV" id="8gWwHoF2Ed" role="1B3o_S" />
      <node concept="17QB3L" id="8gWwHoF2Ee" role="1tU5fm" />
    </node>
    <node concept="q3mfD" id="6fFytDeO002" role="jymVt">
      <property role="TrG5h" value="execute" />
      <ref role="2VtyIY" to="slm6:4ubqdNOF9cA" resolve="execute" />
      <node concept="3Tm1VV" id="8gWwHoF2Ef" role="1B3o_S" />
      <node concept="ffn8J" id="6fFytDeO003" role="3clF46">
        <property role="TrG5h" value="m" />
        <ref role="ffrpq" to="slm6:7fCCGqboj9J" resolve="m" />
        <node concept="3uibUv" id="8gWwHoF2Eg" role="1tU5fm">
          <ref role="3uigEE" to="lui2:~SModule" resolve="SModule" />
        </node>
      </node>
      <node concept="q3mfm" id="8gWwHoF2Eh" role="3clF45">
        <ref role="q3mfh" to="slm6:4F5w8gPXEEe" />
        <ref role="1QQUv3" node="6fFytDeO002" resolve="execute" />
      </node>
      <node concept="3clFbS" id="8gWwHoF2Ei" role="3clF47">
        <node concept="3cpWs8" id="8gWwHoF7fK" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7fD" role="3cpWs9">
            <property role="TrG5h" value="mindMapConcept" />
            <node concept="3uibUv" id="8gWwHoF7fE" role="1tU5fm">
              <ref role="3uigEE" to="c17a:~SConcept" resolve="SConcept" />
            </node>
            <node concept="2YIFZM" id="8gWwHoF7fF" role="33vP2m">
              <ref role="1Pybhc" to="2k9e:~MetaAdapterFactory" resolve="MetaAdapterFactory" />
              <ref role="37wK5l" to="2k9e:~MetaAdapterFactory.getConcept(long,long,long,java.lang.String)" resolve="getConcept" />
              <node concept="1adDum" id="8gWwHoF7fG" role="37wK5m">
                <property role="1adDun" value="3743218055569361472L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7fH" role="37wK5m">
                <property role="1adDun" value="-7378228851369770984L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7fI" role="37wK5m">
                <property role="1adDun" value="79242395703866767L" />
              </node>
              <node concept="Xl_RD" id="8gWwHoF7fJ" role="37wK5m">
                <property role="Xl_RC" value="jetbrains.mps.samples.mindmaps.structure.MindMap" />
              </node>
            </node>
          </node>
        </node>
        <node concept="3cpWs8" id="8gWwHoF7fS" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7fL" role="3cpWs9">
            <property role="TrG5h" value="thoughtConcept" />
            <node concept="3uibUv" id="8gWwHoF7fM" role="1tU5fm">
              <ref role="3uigEE" to="c17a:~SConcept" resolve="SConcept" />
            </node>
            <node concept="2YIFZM" id="8gWwHoF7fN" role="33vP2m">
              <ref role="1Pybhc" to="2k9e:~MetaAdapterFactory" resolve="MetaAdapterFactory" />
              <ref role="37wK5l" to="2k9e:~MetaAdapterFactory.getConcept(long,long,long,java.lang.String)" resolve="getConcept" />
              <node concept="1adDum" id="8gWwHoF7fO" role="37wK5m">
                <property role="1adDun" value="3743218055569361472L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7fP" role="37wK5m">
                <property role="1adDun" value="-7378228851369770984L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7fQ" role="37wK5m">
                <property role="1adDun" value="79242395703884488L" />
              </node>
              <node concept="Xl_RD" id="8gWwHoF7fR" role="37wK5m">
                <property role="Xl_RC" value="jetbrains.mps.samples.mindmaps.structure.Thought" />
              </node>
            </node>
          </node>
        </node>
        <node concept="3cpWs8" id="8gWwHoF7g0" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7fT" role="3cpWs9">
            <property role="TrG5h" value="coreConcept" />
            <node concept="3uibUv" id="8gWwHoF7fU" role="1tU5fm">
              <ref role="3uigEE" to="c17a:~SConcept" resolve="SConcept" />
            </node>
            <node concept="2YIFZM" id="8gWwHoF7fV" role="33vP2m">
              <ref role="1Pybhc" to="2k9e:~MetaAdapterFactory" resolve="MetaAdapterFactory" />
              <ref role="37wK5l" to="2k9e:~MetaAdapterFactory.getConcept(long,long,long,java.lang.String)" resolve="getConcept" />
              <node concept="1adDum" id="8gWwHoF7fW" role="37wK5m">
                <property role="1adDun" value="3743218055569361472L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7fX" role="37wK5m">
                <property role="1adDun" value="-7378228851369770984L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7fY" role="37wK5m">
                <property role="1adDun" value="5058522826399342676L" />
              </node>
              <node concept="Xl_RD" id="8gWwHoF7fZ" role="37wK5m">
                <property role="Xl_RC" value="jetbrains.mps.samples.mindmaps.structure.CoreThrought" />
              </node>
            </node>
          </node>
        </node>
        <node concept="3cpWs8" id="8gWwHoF7g9" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7g1" role="3cpWs9">
            <property role="TrG5h" value="summaryProp" />
            <node concept="3uibUv" id="8gWwHoF7g2" role="1tU5fm">
              <ref role="3uigEE" to="c17a:~SProperty" resolve="SProperty" />
            </node>
            <node concept="2YIFZM" id="8gWwHoF7g3" role="33vP2m">
              <ref role="1Pybhc" to="2k9e:~MetaAdapterFactory" resolve="MetaAdapterFactory" />
              <ref role="37wK5l" to="2k9e:~MetaAdapterFactory.getProperty(long,long,long,long,java.lang.String)" resolve="getProperty" />
              <node concept="1adDum" id="8gWwHoF7g4" role="37wK5m">
                <property role="1adDun" value="3743218055569361472L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7g5" role="37wK5m">
                <property role="1adDun" value="-7378228851369770984L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7g6" role="37wK5m">
                <property role="1adDun" value="79242395703866767L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7g7" role="37wK5m">
                <property role="1adDun" value="7100000000000000001L" />
              </node>
              <node concept="Xl_RD" id="8gWwHoF7g8" role="37wK5m">
                <property role="Xl_RC" value="summary" />
              </node>
            </node>
          </node>
        </node>
        <node concept="3cpWs8" id="8gWwHoF7gi" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7ga" role="3cpWs9">
            <property role="TrG5h" value="priorityProp" />
            <node concept="3uibUv" id="8gWwHoF7gb" role="1tU5fm">
              <ref role="3uigEE" to="c17a:~SProperty" resolve="SProperty" />
            </node>
            <node concept="2YIFZM" id="8gWwHoF7gc" role="33vP2m">
              <ref role="1Pybhc" to="2k9e:~MetaAdapterFactory" resolve="MetaAdapterFactory" />
              <ref role="37wK5l" to="2k9e:~MetaAdapterFactory.getProperty(long,long,long,long,java.lang.String)" resolve="getProperty" />
              <node concept="1adDum" id="8gWwHoF7gd" role="37wK5m">
                <property role="1adDun" value="3743218055569361472L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7ge" role="37wK5m">
                <property role="1adDun" value="-7378228851369770984L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7gf" role="37wK5m">
                <property role="1adDun" value="79242395703884488L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7gg" role="37wK5m">
                <property role="1adDun" value="7100000000000000002L" />
              </node>
              <node concept="Xl_RD" id="8gWwHoF7gh" role="37wK5m">
                <property role="Xl_RC" value="priority" />
              </node>
            </node>
          </node>
        </node>
        <node concept="3cpWs8" id="8gWwHoF7gr" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7gj" role="3cpWs9">
            <property role="TrG5h" value="clickedProp" />
            <node concept="3uibUv" id="8gWwHoF7gk" role="1tU5fm">
              <ref role="3uigEE" to="c17a:~SProperty" resolve="SProperty" />
            </node>
            <node concept="2YIFZM" id="8gWwHoF7gl" role="33vP2m">
              <ref role="1Pybhc" to="2k9e:~MetaAdapterFactory" resolve="MetaAdapterFactory" />
              <ref role="37wK5l" to="2k9e:~MetaAdapterFactory.getProperty(long,long,long,long,java.lang.String)" resolve="getProperty" />
              <node concept="1adDum" id="8gWwHoF7gm" role="37wK5m">
                <property role="1adDun" value="3743218055569361472L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7gn" role="37wK5m">
                <property role="1adDun" value="-7378228851369770984L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7go" role="37wK5m">
                <property role="1adDun" value="79242395703953958L" />
              </node>
              <node concept="1adDum" id="8gWwHoF7gp" role="37wK5m">
                <property role="1adDun" value="5871420002487302178L" />
              </node>
              <node concept="Xl_RD" id="8gWwHoF7gq" role="37wK5m">
                <property role="Xl_RC" value="myIsClicked" />
              </node>
            </node>
          </node>
        </node>
        <node concept="1DcWWT" id="8gWwHoF7gs" role="3cqZAp">
          <node concept="3cpWsn" id="8gWwHoF7gt" role="1Duv9x">
            <property role="TrG5h" value="model" />
            <node concept="3uibUv" id="8gWwHoF7gu" role="1tU5fm">
              <ref role="3uigEE" to="mhbf:~SModel" resolve="SModel" />
            </node>
          </node>
          <node concept="2OqwBi" id="8gWwHoF7gx" role="1DdaDG">
            <node concept="37vLTw" id="8gWwHoF7gw" role="2Oq$k0">
              <ref role="3cqZAo" node="6fFytDeO003" resolve="m" />
            </node>
            <node concept="liA8E" id="8gWwHoF7gv" role="2OqNvi">
              <ref role="37wK5l" to="lui2:~SModule.getModels()" resolve="getModels" />
            </node>
          </node>
          <node concept="3clFbS" id="8gWwHoF7gy" role="2LFqv$">
            <node concept="1DcWWT" id="8gWwHoF7gz" role="3cqZAp">
              <node concept="3cpWsn" id="8gWwHoF7g$" role="1Duv9x">
                <property role="TrG5h" value="root" />
                <node concept="3uibUv" id="8gWwHoF7g_" role="1tU5fm">
                  <ref role="3uigEE" to="mhbf:~SNode" resolve="SNode" />
                </node>
              </node>
              <node concept="2OqwBi" id="8gWwHoF7gC" role="1DdaDG">
                <node concept="37vLTw" id="8gWwHoF7gB" role="2Oq$k0">
                  <ref role="3cqZAo" node="8gWwHoF7gt" resolve="model" />
                </node>
                <node concept="liA8E" id="8gWwHoF7gA" role="2OqNvi">
                  <ref role="37wK5l" to="mhbf:~SModel.getRootNodes()" resolve="getRootNodes" />
                </node>
              </node>
              <node concept="3clFbS" id="8gWwHoF7gD" role="2LFqv$">
                <node concept="3clFbJ" id="8gWwHoF7gE" role="3cqZAp">
                  <node concept="2OqwBi" id="8gWwHoF7gI" role="3clFbw">
                    <node concept="37vLTw" id="8gWwHoF7gH" role="2Oq$k0">
                      <ref role="3cqZAo" node="8gWwHoF7g$" resolve="root" />
                    </node>
                    <node concept="liA8E" id="8gWwHoF7gF" role="2OqNvi">
                      <ref role="37wK5l" to="mhbf:~SNode.isInstanceOfConcept(org.jetbrains.mps.openapi.language.SAbstractConcept)" resolve="isInstanceOfConcept" />
                      <node concept="37vLTw" id="8gWwHoF7gG" role="37wK5m">
                        <ref role="3cqZAo" node="8gWwHoF7fD" resolve="mindMapConcept" />
                      </node>
                    </node>
                  </node>
                  <node concept="3clFbS" id="8gWwHoF7gJ" role="3clFbx">
                    <node concept="3cpWs8" id="8gWwHoF7gQ" role="3cqZAp">
                      <node concept="3cpWsn" id="8gWwHoF7gK" role="3cpWs9">
                        <property role="TrG5h" value="existingSummary" />
                        <node concept="3uibUv" id="8gWwHoF7gL" role="1tU5fm">
                          <ref role="3uigEE" to="wyt6:~String" resolve="String" />
                        </node>
                        <node concept="2OqwBi" id="8gWwHoF7gP" role="33vP2m">
                          <node concept="37vLTw" id="8gWwHoF7gO" role="2Oq$k0">
                            <ref role="3cqZAo" node="8gWwHoF7g$" resolve="root" />
                          </node>
                          <node concept="liA8E" id="8gWwHoF7gM" role="2OqNvi">
                            <ref role="37wK5l" to="mhbf:~SNode.getProperty(org.jetbrains.mps.openapi.language.SProperty)" resolve="getProperty" />
                            <node concept="37vLTw" id="8gWwHoF7gN" role="37wK5m">
                              <ref role="3cqZAo" node="8gWwHoF7g1" resolve="summaryProp" />
                            </node>
                          </node>
                        </node>
                      </node>
                    </node>
                    <node concept="3clFbJ" id="8gWwHoF7gR" role="3cqZAp">
                      <node concept="22lmx$" id="8gWwHoF7gW" role="3clFbw">
                        <node concept="3clFbC" id="8gWwHoF7gS" role="3uHU7B">
                          <node concept="37vLTw" id="8gWwHoF7gT" role="3uHU7B">
                            <ref role="3cqZAo" node="8gWwHoF7gK" resolve="existingSummary" />
                          </node>
                          <node concept="10Nm6u" id="8gWwHoF7gU" role="3uHU7w" />
                        </node>
                        <node concept="2OqwBi" id="8gWwHoF7gY" role="3uHU7w">
                          <node concept="37vLTw" id="8gWwHoF7gX" role="2Oq$k0">
                            <ref role="3cqZAo" node="8gWwHoF7gK" resolve="existingSummary" />
                          </node>
                          <node concept="liA8E" id="8gWwHoF7gV" role="2OqNvi">
                            <ref role="37wK5l" to="wyt6:~String.isEmpty()" resolve="isEmpty" />
                          </node>
                        </node>
                      </node>
                      <node concept="3clFbS" id="8gWwHoF7gZ" role="3clFbx">
                        <node concept="3clFbF" id="8gWwHoF7h3" role="3cqZAp">
                          <node concept="2OqwBi" id="8gWwHoF7h5" role="3clFbG">
                            <node concept="37vLTw" id="8gWwHoF7h4" role="2Oq$k0">
                              <ref role="3cqZAo" node="8gWwHoF7g$" resolve="root" />
                            </node>
                            <node concept="liA8E" id="8gWwHoF7h0" role="2OqNvi">
                              <ref role="37wK5l" to="mhbf:~SNode.setProperty(org.jetbrains.mps.openapi.language.SProperty,java.lang.String)" resolve="setProperty" />
                              <node concept="37vLTw" id="8gWwHoF7h1" role="37wK5m">
                                <ref role="3cqZAo" node="8gWwHoF7g1" resolve="summaryProp" />
                              </node>
                              <node concept="Xl_RD" id="8gWwHoF7h2" role="37wK5m">
                                <property role="Xl_RC" value="Migrated from v1" />
                              </node>
                            </node>
                          </node>
                        </node>
                      </node>
                    </node>
                    <node concept="1DcWWT" id="8gWwHoF7h6" role="3cqZAp">
                      <node concept="3cpWsn" id="8gWwHoF7h7" role="1Duv9x">
                        <property role="TrG5h" value="child" />
                        <node concept="3uibUv" id="8gWwHoF7h8" role="1tU5fm">
                          <ref role="3uigEE" to="mhbf:~SNode" resolve="SNode" />
                        </node>
                      </node>
                      <node concept="2OqwBi" id="8gWwHoF7hb" role="1DdaDG">
                        <node concept="37vLTw" id="8gWwHoF7ha" role="2Oq$k0">
                          <ref role="3cqZAo" node="8gWwHoF7g$" resolve="root" />
                        </node>
                        <node concept="liA8E" id="8gWwHoF7h9" role="2OqNvi">
                          <ref role="37wK5l" to="mhbf:~SNode.getChildren()" resolve="getChildren" />
                        </node>
                      </node>
                      <node concept="3clFbS" id="8gWwHoF7hc" role="2LFqv$">
                        <node concept="3clFbJ" id="8gWwHoF7hd" role="3cqZAp">
                          <node concept="2OqwBi" id="8gWwHoF7hh" role="3clFbw">
                            <node concept="37vLTw" id="8gWwHoF7hg" role="2Oq$k0">
                              <ref role="3cqZAo" node="8gWwHoF7h7" resolve="child" />
                            </node>
                            <node concept="liA8E" id="8gWwHoF7he" role="2OqNvi">
                              <ref role="37wK5l" to="mhbf:~SNode.isInstanceOfConcept(org.jetbrains.mps.openapi.language.SAbstractConcept)" resolve="isInstanceOfConcept" />
                              <node concept="37vLTw" id="8gWwHoF7hf" role="37wK5m">
                                <ref role="3cqZAo" node="8gWwHoF7fL" resolve="thoughtConcept" />
                              </node>
                            </node>
                          </node>
                          <node concept="3clFbS" id="8gWwHoF7hi" role="3clFbx">
                            <node concept="3cpWs8" id="8gWwHoF7hp" role="3cqZAp">
                              <node concept="3cpWsn" id="8gWwHoF7hj" role="3cpWs9">
                                <property role="TrG5h" value="existingPriority" />
                                <node concept="3uibUv" id="8gWwHoF7hk" role="1tU5fm">
                                  <ref role="3uigEE" to="wyt6:~String" resolve="String" />
                                </node>
                                <node concept="2OqwBi" id="8gWwHoF7ho" role="33vP2m">
                                  <node concept="37vLTw" id="8gWwHoF7hn" role="2Oq$k0">
                                    <ref role="3cqZAo" node="8gWwHoF7h7" resolve="child" />
                                  </node>
                                  <node concept="liA8E" id="8gWwHoF7hl" role="2OqNvi">
                                    <ref role="37wK5l" to="mhbf:~SNode.getProperty(org.jetbrains.mps.openapi.language.SProperty)" resolve="getProperty" />
                                    <node concept="37vLTw" id="8gWwHoF7hm" role="37wK5m">
                                      <ref role="3cqZAo" node="8gWwHoF7ga" resolve="priorityProp" />
                                    </node>
                                  </node>
                                </node>
                              </node>
                            </node>
                            <node concept="3clFbJ" id="8gWwHoF7hq" role="3cqZAp">
                              <node concept="22lmx$" id="8gWwHoF7hv" role="3clFbw">
                                <node concept="3clFbC" id="8gWwHoF7hr" role="3uHU7B">
                                  <node concept="37vLTw" id="8gWwHoF7hs" role="3uHU7B">
                                    <ref role="3cqZAo" node="8gWwHoF7hj" resolve="existingPriority" />
                                  </node>
                                  <node concept="10Nm6u" id="8gWwHoF7ht" role="3uHU7w" />
                                </node>
                                <node concept="2OqwBi" id="8gWwHoF7hx" role="3uHU7w">
                                  <node concept="37vLTw" id="8gWwHoF7hw" role="2Oq$k0">
                                    <ref role="3cqZAo" node="8gWwHoF7hj" resolve="existingPriority" />
                                  </node>
                                  <node concept="liA8E" id="8gWwHoF7hu" role="2OqNvi">
                                    <ref role="37wK5l" to="wyt6:~String.isEmpty()" resolve="isEmpty" />
                                  </node>
                                </node>
                              </node>
                              <node concept="3clFbS" id="8gWwHoF7hy" role="3clFbx">
                                <node concept="3clFbF" id="8gWwHoF7hO" role="3cqZAp">
                                  <node concept="2OqwBi" id="8gWwHoF7hQ" role="3clFbG">
                                    <node concept="37vLTw" id="8gWwHoF7hP" role="2Oq$k0">
                                      <ref role="3cqZAo" node="8gWwHoF7h7" resolve="child" />
                                    </node>
                                    <node concept="liA8E" id="8gWwHoF7hM" role="2OqNvi">
                                      <ref role="37wK5l" to="mhbf:~SNode.setProperty(org.jetbrains.mps.openapi.language.SProperty,java.lang.String)" resolve="setProperty" />
                                      <node concept="37vLTw" id="8gWwHoF7hN" role="37wK5m">
                                        <ref role="3cqZAo" node="8gWwHoF7ga" resolve="priorityProp" />
                                      </node>
                                      <node concept="3K4zz7" id="8gWwHoF7hJ" role="37wK5m">
                                        <node concept="22lmx$" id="8gWwHoF7hE" role="3K4Cdx">
                                          <node concept="2OqwBi" id="8gWwHoF7hG" role="3uHU7B">
                                            <node concept="37vLTw" id="8gWwHoF7hF" role="2Oq$k0">
                                              <ref role="3cqZAo" node="8gWwHoF7h7" resolve="child" />
                                            </node>
                                            <node concept="liA8E" id="8gWwHoF7hz" role="2OqNvi">
                                              <ref role="37wK5l" to="mhbf:~SNode.isInstanceOfConcept(org.jetbrains.mps.openapi.language.SAbstractConcept)" resolve="isInstanceOfConcept" />
                                              <node concept="37vLTw" id="8gWwHoF7h$" role="37wK5m">
                                                <ref role="3cqZAo" node="8gWwHoF7fT" resolve="coreConcept" />
                                              </node>
                                            </node>
                                          </node>
                                          <node concept="2OqwBi" id="8gWwHoF7hI" role="3uHU7w">
                                            <node concept="Xl_RD" id="8gWwHoF7hH" role="2Oq$k0">
                                              <property role="Xl_RC" value="true" />
                                            </node>
                                            <node concept="liA8E" id="8gWwHoF7hB" role="2OqNvi">
                                              <ref role="37wK5l" to="wyt6:~String.equals(java.lang.Object)" resolve="equals" />
                                              <node concept="2OqwBi" id="8gWwHoF7hD" role="37wK5m">
                                                <node concept="37vLTw" id="8gWwHoF7hC" role="2Oq$k0">
                                                  <ref role="3cqZAo" node="8gWwHoF7h7" resolve="child" />
                                                </node>
                                                <node concept="liA8E" id="8gWwHoF7h_" role="2OqNvi">
                                                  <ref role="37wK5l" to="mhbf:~SNode.getProperty(org.jetbrains.mps.openapi.language.SProperty)" resolve="getProperty" />
                                                  <node concept="37vLTw" id="8gWwHoF7hA" role="37wK5m">
                                                    <ref role="3cqZAo" node="8gWwHoF7gj" resolve="clickedProp" />
                                                  </node>
                                                </node>
                                              </node>
                                            </node>
                                          </node>
                                        </node>
                                        <node concept="Xl_RD" id="8gWwHoF7hK" role="3K4E3e">
                                          <property role="Xl_RC" value="high" />
                                        </node>
                                        <node concept="Xl_RD" id="8gWwHoF7hL" role="3K4GZi">
                                          <property role="Xl_RC" value="normal" />
                                        </node>
                                      </node>
                                    </node>
                                  </node>
                                </node>
                              </node>
                            </node>
                          </node>
                        </node>
                      </node>
                    </node>
                  </node>
                </node>
              </node>
            </node>
          </node>
        </node>
      </node>
    </node>
  </node>
</model>

